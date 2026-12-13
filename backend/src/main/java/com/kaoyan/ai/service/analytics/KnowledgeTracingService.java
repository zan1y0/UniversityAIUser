/**
 * 文件说明：知识追踪业务服务，整理作答证据、调用预测器、缓存和记录结果，并兼容既有统计及推荐响应。
 */
package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.infrastructure.ai.MasteryPredictor;
import com.kaoyan.ai.infrastructure.ai.RuleMasteryPredictor;
import com.kaoyan.ai.persistence.mapper.TeachingMapper;
import com.kaoyan.ai.persistence.repository.PredictionResultRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 知识追踪业务服务，整理作答证据、调用预测器、缓存和记录结果，并兼容既有统计及推荐响应。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code CatalogService catalog}；{@code TrainingSequenceService training}；{@code MasteryPredictor predictor}；{@code RuleMasteryPredictor rules}；{@code PredictionResultRepository results}；{@code Map<CacheKey, Result> cache}。</p>
 */
@Service
public class KnowledgeTracingService {
  private static final Logger LOG = LoggerFactory.getLogger(KnowledgeTracingService.class);
  private static final int CACHE_LIMIT = 512;
  private static final int MODEL_HISTORY = 100;
  private final CatalogService catalog;
  private final TrainingSequenceService training;
  private final MasteryPredictor predictor;
  private final RuleMasteryPredictor rules;
  private final PredictionResultRepository results;
  private final TeachingMapper teaching;
  private final Map<CacheKey, Result> cache = new LinkedHashMap<>(16, 0.75f, true);

  /**
   * 创建KnowledgeTracingService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param catalog 公共目录查询服务
   * @param training 训练序列整理服务
   * @param predictor 统一掌握度预测接口
   * @param rules 规则掌握度预测器
   * @param results 预测结果审计仓储
   * @param teaching 师生指导关系查询，用于教师代查学生掌握度时校验授权
   */
  public KnowledgeTracingService(CatalogService catalog, TrainingSequenceService training,
      MasteryPredictor predictor, RuleMasteryPredictor rules, PredictionResultRepository results,
      TeachingMapper teaching) {
    this.catalog = catalog;
    this.training = training;
    this.predictor = predictor;
    this.rules = rules;
    this.results = results;
    this.teaching = teaching;
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param context 执行环境或领域请求上下文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext context) {
    long start = System.nanoTime();
    if ("op141".equals(op)) {
      ObjectNode batch = training.export(context);
      LOG.info("knowledgeTracing operation={} latencyMs={} source=export schemaVersion={} pageSize={}",
          op, (System.nanoTime() - start) / 1_000_000, batch.path("schemaVersion").asText(),
          batch.path("items").size());
      return batch;
    }
    String subject = context.q("subjectId");
    String actor = context.user();
    // 默认按本人身份估算；教师携带 studentId 时先校验指导关系，再以学生归属读取证据。
    String owner = owner(actor, context.q("studentId"));
    Input input = input(owner, subject, null, null);
    CacheKey key = key(owner, subject, input);
    Result result = cached(key);
    boolean hit = result != null;
    if (!hit) {
      result = calculate(owner, subject, input);
      remember(key, result);
    }
    boolean recommendations = "op140".equals(op);
    LOG.info(
        "knowledgeTracing operation={} latencyMs={} source={} fallbackReason={} modelVersion={} predictorVersion={} cacheHit={} teacherView={}",
        op, (System.nanoTime() - start) / 1_000_000,
        recommendations ? result.recommendationSource() : result.masterySource(),
        recommendations ? result.recommendationFallback() : result.masteryFallback(),
        recommendations ? result.recommendationVersion() : result.masteryVersion(), predictor.version(), hit,
        !owner.equals(actor));
    ObjectNode response = obj("subjectId", subject, "asOf", result.asOf().toString(), "items",
        recommendations ? result.recommendations() : result.mastery(), "algorithmVersion",
        recommendations ? result.recommendationVersion() : result.masteryVersion());
    results.save(actor, subject, op, response.path("algorithmVersion").asText(),
        (System.nanoTime() - start) / 1_000_000, hit, response);
    return response;
  }

  /**
   * 解析本次估算归属的学生 ID：未携带 studentId 时即本人；携带时必须存在有效指导关系，避免教师读取任意学生数据。
   * <p>业务拒绝：FORBIDDEN：该学生尚未授权你作为指导老师。</p>
   *
   * @param actor 当前登录用户 ID，作为代查行为的操作者
   * @param requested 查询参数中的目标学生 ID，可为空
   * @return 本次掌握度估算实际归属的学生 ID
   */
  private String owner(String actor, String requested) {
    if (requested == null || requested.isBlank() || requested.equals(actor)) return actor;
    if (teaching.related(actor, requested) != 1)
      throw new ApiException(403, "FORBIDDEN", "该学生尚未授权你作为指导老师");
    return requested;
  }

  /**
   * 旧接口保留自己的日期、统计分母和字段，只替换有样本的有效模型估计。
   * 按用户和科目生成预测结果，将有效估计填入既有统计响应，保留原接口的日期窗口和统计字段并记录审计。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   * @param operation 业务操作标识
   * @param response 当前 HTTP 响应，用于返回状态、响应头或认证 Cookie
   */
  public void applyLegacy(String user, String subject, LocalDate from, LocalDate to,
      String operation, ObjectNode response) {
    long start = System.nanoTime();
    Input input = input(user, subject, from, to);
    CacheKey key = key(user, subject, input);
    Result result = cached(key);
    boolean hit = result != null;
    if (result == null) {
      result = calculate(user, subject, input);
      remember(key, result);
    }
    Map<String, JsonNode> estimates = new HashMap<>();
    for (JsonNode item : result.mastery()) estimates.put(item.path("knowledgeId").asText(), item);
    boolean used = false;
    for (JsonNode item : response.path("items")) {
      JsonNode estimate = estimates.get(item.path("knowledgeId").asText());
      if (item.hasNonNull("mastery") && estimate != null
          && modelSource(estimate) && estimate.hasNonNull("mastery")) {
        ((ObjectNode) item).set("mastery", estimate.get("mastery"));
        used = true;
      }
    }
    response.put("algorithmVersion", used ? result.masteryVersion() : RuleMasteryPredictor.VERSION);
    results.save(user, subject, operation, response.path("algorithmVersion").asText(),
        (System.nanoTime() - start) / 1_000_000, hit, response);
  }

  /**
   * 汇集科目知识点、题库及用户训练序列，形成掌握度预测和推荐所需的完整输入。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   * @return 处理得到的 {@code Input} 对象，供调用链后续步骤使用
   */
  private Input input(String user, String subject, LocalDate from, LocalDate to) {
    var nodes = catalog.learningNodes(catalog.subject(subject));
    var questions = catalog.questions(subject, null, null);
    var sequence = training.sequence(user, subject, Instant.now()).stream()
        .filter(row -> row.path("correct").isBoolean())
        .filter(row -> from == null || ("practice".equals(row.path("source").asText())
            && !Instant.parse(row.path("createdAt").asText()).atZone(ZONE).toLocalDate().isBefore(from)
            && !Instant.parse(row.path("createdAt").asText()).atZone(ZONE).toLocalDate().isAfter(to)))
        .toList();
    return new Input(nodes, questions, sequence);
  }

  /**
   * 将完整预测输入计算为摘要并结合用户与科目构造缓存键，输入证据变化时自然失效。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param input 预测或择校规则的完整输入
   * @return 处理得到的 {@code CacheKey} 对象，供调用链后续步骤使用
   */
  private CacheKey key(String user, String subject, Input input) {
    // 比较完整输入，作答、评分、题库或先修关系变化立即失效，最多保留 512 个键。
    try {
      String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(input.toString().getBytes(StandardCharsets.UTF_8)));
      return new CacheKey(user, subject, predictor.version(), fingerprint);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 在本机有界缓存中保存预测结果，超过容量时移除最早条目。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param result 当前步骤返回的业务或模型结果
   */
  private void remember(CacheKey key, Result result) {
    synchronized (cache) {
      cache.put(key, result);
      if (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
    }
  }

  /**
   * 读取本机预测结果缓存，发现过期则删除并返回未命中。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 处理得到的 {@code Result} 对象，供调用链后续步骤使用
   */
  private Result cached(CacheKey key) {
    synchronized (cache) {
      Result result = cache.get(key);
      if (result != null && !result.expiresAt().isAfter(Instant.now())) {
        cache.remove(key);
        return null;
      }
      return result;
    }
  }

  /**
   * 根据训练证据调用预测器，验证估计并结合规则与先修关系生成掌握度和推荐结果。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param input 预测或择校规则的完整输入
   * @return 处理得到的 {@code Result} 对象，供调用链后续步骤使用
   */
  private Result calculate(String user, String subject, Input input) {
    var nodes = input.nodes();
    List<ObjectNode> questions = input.questions();
    Instant asOf = Instant.now();
    var sequence = input.sequence();
    var evidence = rules.summarize(sequence);
    var candidates = questions.stream().map(q -> q.path("knowledgeId").asText())
        .filter(id -> !id.isBlank()).distinct().sorted().toList();
    Map<String, String> questionIds = new HashMap<>();
    for (JsonNode question : questions)
      questionIds.put(question.path("versionId").asText(), question.path("id").asText());
    var prediction = predictOnce(user, subject, sequence, questionIds, candidates);
    JsonNode output = prediction.orElseGet(() -> obj());
    // 单调性约束：模型对「整条交错序列」重算，最近几条作答的隐状态会串到其它知识点上，
    // 实测出现「刚答对，该点掌握度反而下降 0.07」「答错反而上升」的方向反转。
    // 这里只约束「最新一条作答所属的知识点」：答对不得低于上一步，答错不得高于上一步。
    // 代价是猜对也会涨一格，属于演示口径的保守选择；其它知识点仍保留模型的跨点迁移。
    JsonNode lastRow = sequence.isEmpty() ? null : sequence.get(sequence.size() - 1);
    JsonNode prevItem = null;
    if (lastRow != null && sequence.size() >= 2) {
      var prevOutput = predictOnce(user, subject, sequence.subList(0, sequence.size() - 1), questionIds, candidates);
      for (JsonNode item : prevOutput.orElseGet(() -> obj()).path("knowledgeMastery"))
        if (lastRow.path("knowledgeId").asText().equals(item.path("knowledgeId").asText())) {
          prevItem = item;
          break;
        }
    }
    Double prevMastery = prevItem == null || unit(prevItem.path("mastery")) == null ? null : unit(prevItem.path("mastery"));
    Boolean lastCorrect = lastRow == null || !lastRow.path("correct").isBoolean() ? null : lastRow.path("correct").asBoolean();
    Map<String, JsonNode> modelItems = new HashMap<>();
    for (JsonNode item : output.path("knowledgeMastery")) {
      if (unit(item.path("mastery")) != null && modelSource(item))
        modelItems.put(item.path("knowledgeId").asText(), item);
    }
    List<ObjectNode> mastery = new ArrayList<>();
    Map<String, ObjectNode> byKnowledge = new HashMap<>();
    for (JsonNode node : nodes) {
      String id = node.path("id").asText();
      var observed = evidence.getOrDefault(id, new RuleMasteryPredictor.Evidence());
      // 没有作答过的知识点必须为 null，不能用模型的冷启动数值冒充已有证据。
      JsonNode item = observed.count() == 0 ? null : modelItems.get(id);
      // 样本数取该知识点累计作答证据条数，不用模型侧「最近 100 条窗口内计数」：
      // 历史满 100 条后窗口会滑动，新作答进一条、最老一条被挤出，窗口计数就原地不动，
      // 演示时看不到「答一题样本 +1」。
      int sampleCount = observed.count();
      // 最新一条作答所属知识点按作答方向夹逼，避免「答对反降 / 答错反升」在演示台出现。
      Double modelMastery = item == null ? null : unit(item.path("mastery"));
      boolean stabilized = false;
      if (lastRow != null && id.equals(lastRow.path("knowledgeId").asText())
          && lastCorrect != null && prevMastery != null && modelMastery != null) {
        double guarded = lastCorrect ? Math.max(modelMastery, prevMastery)
            : Math.min(modelMastery, prevMastery);
        if (Math.abs(guarded - modelMastery) > 1e-9) {
          modelMastery = guarded;
          stabilized = true;
        }
      }
      ObjectNode estimate = obj("knowledgeId", id, "sampleCount", sampleCount,
          "mastery", item == null ? observed.mastery() : modelMastery,
          "confidence", item == null ? null : unit(item.path("confidence")),
          "stddev", item == null ? null : unit(item.path("stddev")),
          "weight", item == null ? null : unit(item.path("weight")),
          "source", item == null ? "rule" : item.path("source").asText(),
          "modelVersion", item == null ? RuleMasteryPredictor.VERSION : predictor.version());
      // 约束命中走日志而不是响应字段：接口响应 schema 是封闭的，不接受附加属性。
      if (stabilized) LOG.info("掌握度按作答方向校正 knowledgeId={} correct={} raw={} out={}",
          id, lastCorrect, unit(item.path("mastery")), modelMastery);
      // 知识点名称取自知识树节点，前端据此展示真实名称而不是 UUID 尾号。
      String nodeName = node.path("name").asText("");
      if (!nodeName.isBlank())
        estimate.put("knowledgeName", nodeName.length() > 256 ? nodeName.substring(0, 256) : nodeName);
      mastery.add(estimate);
      byKnowledge.put(id, estimate);
    }
    long modelCount = mastery.stream().filter(this::modelSource).count();
    var sources = mastery.stream().map(item -> item.path("source").asText()).distinct().toList();
    String masterySource = sources.isEmpty() ? "rule" : sources.size() == 1 ? sources.get(0) : "mixed";
    var ranking = rank(questions, output.path("recommendedQuestions"), evidence, byKnowledge);
    Map<String, JsonNode> remoteRecommendations = new HashMap<>();
    for (JsonNode item : output.path("recommendedQuestions"))
      remoteRecommendations.putIfAbsent(item.path("questionId").asText(), item);
    List<ObjectNode> recommendations = new ArrayList<>();
    Map<String, JsonNode> nodeIndex = new HashMap<>();
    for (JsonNode node : nodes) nodeIndex.put(node.path("id").asText(), node);
    for (ObjectNode question : ranking.questions().stream().limit(10).toList()) {
      String id = question.path("knowledgeId").asText();
      var estimate = byKnowledge.getOrDefault(id, obj());
      JsonNode remote = remoteRecommendations.get(question.path("id").asText());
      boolean modelRecommendation = "model".equals(ranking.source()) && remote != null;
      // 契约要求带知识点名与题干摘要；只给 ID 的话前端只能显示「知识点」三个字，老师看不出推的是什么。
      String nodeName = nodeIndex.getOrDefault(id, obj()).path("name").asText("");
      if (nodeName.isBlank()) nodeName = estimate.path("knowledgeName").asText("");
      if (nodeName.isBlank()) nodeName = id;
      String stem = question.path("stem").asText("");
      ObjectNode explanation = modelRecommendation && remote.path("reason").isTextual()
          && !remote.path("reason").asText().isBlank()
          && remote.path("reason").asText().length() <= 512
          ? obj("code", "MODEL_RANK", "message", remote.path("reason").asText())
          : reason(id, nodeIndex.getOrDefault(id, obj()), evidence, byKnowledge, ranking.source());
      recommendations.add(obj("questionVersionId", question.get("versionId"), "knowledgeId", id,
          "questionId", question.get("id"), "rank", recommendations.size() + 1,
          "knowledgeName", truncate(nodeName, 256), "questionStem", truncate(stem, 2000),
          "ucbScore", modelRecommendation ? finite(remote.path("ucbScore")) : null,
          "confidence", modelRecommendation ? unit(remote.path("confidence")) : estimate.get("confidence"), "stddev", estimate.get("stddev"),
          "weight", estimate.get("weight"), "source",
          modelRecommendation && "blend".equals(remote.path("source").asText()) ? "blend" : ranking.source(),
          "modelVersion", ranking.version(),
          "reason", explanation));
    }
    String unavailable = predictor.enabled() ? "model_unavailable_or_invalid" : "model_disabled";
    return new Result(asOf, Instant.now().plusSeconds(60), mastery, recommendations, masterySource,
        ranking.source(), modelCount == 0 ? RuleMasteryPredictor.VERSION : predictor.version(),
        ranking.version(), modelCount == 0 ? unavailable : modelCount < mastery.size() ? "partial_model_output" : "none",
        "model".equals(ranking.source()) ? "none" : predictor.version().equals(output.path("modelVersion").asText())
            ? "no_valid_model_recommendations" : unavailable);
  }

  /**
   * 按给定作答序列请求一次模型，序列只取最近 {@code MODEL_HISTORY} 条以对齐训练窗口。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param sequence 按作答时间升序的训练序列
   * @param questionIds 题目版本到题目 ID 的映射
   * @param candidates 模型需要给出掌握度的知识点集合
   * @return 模型输出；不可用或不合规时返回空 Optional，由调用方降级为规则口径
   */
  private Optional<JsonNode> predictOnce(String user, String subject, List<ObjectNode> sequence,
      Map<String, String> questionIds, List<String> candidates) {
    var recentSequence = sequence.subList(Math.max(0, sequence.size() - MODEL_HISTORY), sequence.size());
    var history = recentSequence.stream()
        .map(row -> obj("questionId", questionIds.getOrDefault(row.path("questionVersionId").asText(),
                row.path("questionVersionId").asText()),
            "knowledgeId", row.path("knowledgeId").asText("__unknown__"),
            "correct", row.path("correct").asBoolean() ? 1 : 0,
            "durationMs", row.path("durationMs").asLong(0),
            "attemptNo", row.path("attemptNo").asInt(1), "answeredAt", row.get("createdAt")))
        .toList();
    return predictor.predict(obj("userId", user, "subjectId", subject, "mode", "practice",
        "history", history, "candidates", candidates, "topK", 10));
  }

  /**
   * 核对推荐题目是否属于当前题库，并结合有效掌握度及规则证据生成可解释的推荐排序。
   *
   * @param questions 候选题目或题目快照列表
   * @param recommended 模型返回的推荐题目集合
   * @param evidence 从历史作答汇总的有效证据
   * @param estimates 按知识点索引的有效掌握度估计
   * @return 处理得到的 {@code Ranking} 对象，供调用链后续步骤使用
   */
  private Ranking rank(List<ObjectNode> questions, JsonNode recommended,
      Map<String, RuleMasteryPredictor.Evidence> evidence, Map<String, ObjectNode> estimates) {
    Map<String, ObjectNode> byId = new LinkedHashMap<>();
    Set<String> ambiguous = new HashSet<>();
    for (ObjectNode question : questions) {
      String id = question.path("id").asText();
      if (byId.putIfAbsent(id, question) != null) ambiguous.add(id);
    }
    List<ObjectNode> remote = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    List<JsonNode> ordered = new ArrayList<>();
    recommended.forEach(ordered::add);
    ordered.sort(Comparator.comparingInt(item -> item.path("rank").asInt(Integer.MAX_VALUE)));
    for (JsonNode item : ordered) {
      String id = item.path("questionId").asText();
      if (byId.containsKey(id) && !ambiguous.contains(id) && seen.add(id)) remote.add(byId.get(id));
    }
    if (!remote.isEmpty()) return new Ranking(remote, "model", predictor.version());

    Comparator<ObjectNode> stable = Comparator.comparing(q -> q.path("versionId").asText());
    var predicted = questions.stream().filter(q -> estimates.containsKey(knowledgeId(q))
        && modelSource(estimates.get(knowledgeId(q)))
        && estimates.get(knowledgeId(q)).hasNonNull("mastery")).toList();
    if (!predicted.isEmpty()) {
      return new Ranking(predicted.stream().sorted(Comparator.<ObjectNode>comparingDouble(
          q -> estimates.get(knowledgeId(q)).path("mastery").asDouble()).thenComparing(stable)).toList(),
          "greedy", "kt-greedy-v1");
    }
    return new Ranking(questions.stream().sorted(Comparator.<ObjectNode>comparingDouble(q -> {
      var observed = evidence.get(knowledgeId(q));
      return observed == null ? 1.0 : observed.mastery();
    }).thenComparing(stable)).toList(), "rule", RuleMasteryPredictor.VERSION);
  }

  /**
   * 根据知识点先修关系、掌握度估计和作答证据生成推荐原因。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param node 待解析的 JSON 节点或知识点
   * @param evidence 从历史作答汇总的有效证据
   * @param estimates 按知识点索引的有效掌握度估计
   * @param source 请求来源、数据来源或推理来源标识
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode reason(String id, JsonNode node, Map<String, RuleMasteryPredictor.Evidence> evidence,
      Map<String, ObjectNode> estimates, String source) {
    for (JsonNode prerequisite : node.path("prerequisiteIds")) {
      String prerequisiteId = prerequisite.asText();
      JsonNode estimate = estimates.getOrDefault(prerequisiteId, obj()).path("mastery");
      if (estimate.isNumber() && estimate.asDouble() < 0.6)
        return obj("code", "PREREQUISITE_WEAK", "message", "该题的先修知识点掌握度低于 60%",
            "prerequisiteId", prerequisiteId, "mastery", estimate);
    }
    var observed = evidence.get(id);
    if (observed != null && observed.recentCorrect() < observed.recentCount())
      return obj("code", "RECENT_ERRORS", "message", "该知识点近 " + observed.recentCount()
          + " 次答对 " + observed.recentCorrect() + " 次", "sampleCount", observed.recentCount(),
          "correctCount", observed.recentCorrect());
    if ("model".equals(source) || "greedy".equals(source))
      return obj("code", "MODEL_RANK", "message", "根据模型估计安排该知识点练习",
          "mastery", estimates.getOrDefault(id, obj()).get("mastery"));
    if (observed != null)
      return obj("code", "REVIEW", "message", "复习已练习的知识点", "sampleCount", observed.count());
    return obj("code", "COLD_START", "message", "该知识点暂无有效作答，推荐练习以建立基线");
  }

  /**
   * 截断超长文本，保证响应字段不超过契约约定的 maxLength。
   *
   * @param value 原始文本，可为 null
   * @param max 允许的最大长度
   * @return 未超长时原样返回，超长时截断到 max
   */
  private static String truncate(String value, int max) {
    if (value == null) return "";
    return value.length() > max ? value.substring(0, max) : value;
  }

  /**
   * 读取题目的知识点标识，作为训练证据与模型估计关联键。
   *
   * @param question 题目数据或评分快照
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String knowledgeId(JsonNode question) {
    return question.path("knowledgeId").asText();
  }

  /** 模型估计和模型/规则融合估计均可参与排序，响应保留原始来源与权重。 */
  private boolean modelSource(JsonNode item) {
    String source = item.path("source").asText();
    return "model".equals(source) || "blend".equals(source);
  }

  /**
   * 仅接受范围在 0 到 1 之间的数值，否则返回 null，防止无效掌握度进入响应。
   *
   * @param node 待解析的 JSON 节点或知识点
   * @return 合法的 0 到 1 数值；缺失、类型不正确或越界时为 null
   */
  private Double unit(JsonNode node) {
    double value = node.asDouble(Double.NaN);
    return node.isNumber() && value >= 0 && value <= 1 ? value : null;
  }

  /**
   * 只返回有限数值，拒绝 NaN 和无穷值进入统计及模型结果。
   *
   * @param node 待解析的 JSON 节点或知识点
   * @return 有限数值；缺失或非有限值时为 null
   */
  private Double finite(JsonNode node) {
    return node.isNumber() && Double.isFinite(node.asDouble()) ? node.asDouble() : null;
  }

  /**
   * 知识追踪推理输入集合，组合知识点、题库和用户训练序列。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param nodes 调用方传入的 {@code nodes}（类型 {@code List<ObjectNode>}），参与本方法说明的处理流程
   * @param questions 候选题目或题目快照列表
   * @param sequence 按顺序整理的训练证据
   */
  private record Input(List<ObjectNode> nodes, List<ObjectNode> questions, List<ObjectNode> sequence) {}
  /**
   * 知识追踪本机缓存键，按用户、科目和完整输入摘要区分预测结果。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param modelVersion 调用方传入的 {@code modelVersion}（类型 {@code String}），参与本方法说明的处理流程
   * @param fingerprint 规范化请求或输入内容的摘要
   */
  private record CacheKey(String user, String subject, String modelVersion, String fingerprint) {}
  /**
   * 题目推荐排序结果及其来源信息，供掌握度接口组织响应。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param questions 候选题目或题目快照列表
   * @param source 请求来源、数据来源或推理来源标识
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   */
  private record Ranking(List<ObjectNode> questions, String source, String version) {}
  /**
   * 知识追踪预测结果，组合掌握度、推荐信息及缓存到期时间。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param asOf 当前流程使用的时间点
   * @param expiresAt 缓存、凭证或邀请到期时刻
   * @param mastery 调用方传入的 {@code mastery}（类型 {@code List<ObjectNode>}），参与本方法说明的处理流程
   * @param recommendations 调用方传入的 {@code recommendations}（类型 {@code List<ObjectNode>}），参与本方法说明的处理流程
   * @param masterySource 调用方传入的 {@code masterySource}（类型 {@code String}），参与本方法说明的处理流程
   * @param recommendationSource 调用方传入的 {@code recommendationSource}（类型 {@code String}），参与本方法说明的处理流程
   * @param masteryVersion 调用方传入的 {@code masteryVersion}（类型 {@code String}），参与本方法说明的处理流程
   * @param recommendationVersion 调用方传入的 {@code recommendationVersion}（类型 {@code String}），参与本方法说明的处理流程
   * @param masteryFallback 调用方传入的 {@code masteryFallback}（类型 {@code String}），参与本方法说明的处理流程
   * @param recommendationFallback 调用方传入的 {@code recommendationFallback}（类型 {@code String}），参与本方法说明的处理流程
   */
  private record Result(Instant asOf, Instant expiresAt, List<ObjectNode> mastery,
      List<ObjectNode> recommendations, String masterySource, String recommendationSource,
      String masteryVersion, String recommendationVersion, String masteryFallback,
      String recommendationFallback) {}
}
