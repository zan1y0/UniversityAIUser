/**
 * 文件说明：练习业务服务，组织练习题、校验作答、判定答案并保存练习和错题相关结果。
 */
package com.kaoyan.ai.service.practice;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.*;
import com.kaoyan.ai.infrastructure.learning.LearningEventOutbox;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.analytics.KnowledgeTracingService;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 练习业务服务，组织练习题、校验作答、判定答案并保存练习和错题相关结果。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}；{@code AttemptMetadata metadata}；{@code KnowledgeTracingService knowledgeTracing}；{@code com.kaoyan.ai.infrastructure.ai.ModelGateway model}。</p>
 */
@Service
public class PracticeService {
  @org.springframework.beans.factory.annotation.Value("${app.learning.independence-cooldown-seconds:1800}")
  private long independenceCooldownSeconds;

  private final RecordRepository db;
  private final CatalogService catalog;
  private final AttemptMetadata metadata;
  private final KnowledgeTracingService knowledgeTracing;
  private final com.kaoyan.ai.infrastructure.ai.ModelGateway model;
  private final LearningEventOutbox outbox;
  private final com.kaoyan.ai.service.analytics.BanditFeedbackService feedback;

  /**
   * 创建PracticeService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   * @param metadata 作答、文件或任务元数据
   * @param model 模型调用组件或模型输出约束
   * @param knowledgeTracing 知识追踪和推荐业务服务
   * @param outbox 学习行为事务性待投递箱
   * @param feedback 在线反馈旁路，作答提交后异步回传推荐奖励
   */
  public PracticeService(
      RecordRepository db, CatalogService catalog, AttemptMetadata metadata,
      com.kaoyan.ai.infrastructure.ai.ModelGateway model, KnowledgeTracingService knowledgeTracing,
      LearningEventOutbox outbox,
      com.kaoyan.ai.service.analytics.BanditFeedbackService feedback) {
    this.db = db;
    this.catalog = catalog;
    this.metadata = metadata;
    this.model = model;
    this.knowledgeTracing = knowledgeTracing;
    this.outbox = outbox;
    this.feedback = feedback;
  }

  /**
   * 依据题目类型检查答案结构和取值，拒绝与题型不匹配的作答。
   *
   * @param question 题目数据或评分快照
   * @param answer 用户提交的答案
   */
  public void validateAnswer(JsonNode question, JsonNode answer) {
    require(question.path("kind").asText().equals(answer.path("kind").asText()), "作答类型与题目不匹配");
    Set<String> options = new HashSet<>();
    for (JsonNode o : question.path("options")) options.add(o.path("id").asText());
    if (answer.has("optionId"))
      require(options.contains(answer.path("optionId").asText()), "选项不属于该题");
    if (answer.has("optionIds"))
      for (JsonNode v : answer.path("optionIds")) require(options.contains(v.asText()), "选项不属于该题");
    require(AttemptMetadata.hasAnswer(answer), "答案不能为空");
  }

  /**
   * 比较标准答案与提交答案，按题型判断是否正确。
   *
   * @param expected 用于判定的标准答案
   * @param answer 用户提交的答案
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean correct(JsonNode expected, JsonNode answer) {
    String kind = expected.path("kind").asText();
    return switch (kind) {
      case "numeric" ->
          new BigDecimal(expected.path("value").asText())
                  .compareTo(new BigDecimal(answer.path("value").asText()))
              == 0;
      case "multipleChoice" -> {
        Set<String> a = new HashSet<>(), b = new HashSet<>();
        expected.path("optionIds").forEach(x -> a.add(x.asText()));
        answer.path("optionIds").forEach(x -> b.add(x.asText()));
        yield a.equals(b);
      }
      case "text" ->
          expected.path("content").asText().strip().equals(answer.path("content").asText().strip());
      default -> expected.equals(answer);
    };
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) {
    String user = c.user();
    JsonNode b = c.body(), q = c.query();
    return switch (op) {
      case "op043" -> {
        catalog.subject(c.b("subjectId"));
        String kid = b.path("knowledgeId").isNull() ? null : c.b("knowledgeId");
        if (kid != null)
          require(
              catalog.knowledge(kid).path("subjectId").asText().equals(c.b("subjectId")),
              "知识点不属于该科目");
        List<ObjectNode> all =
            new ArrayList<>(catalog.questions(c.b("subjectId"), kid, c.b("difficulty")));
        require(!all.isEmpty(), "题库中暂无符合条件的题目");
        Collections.shuffle(all);
        int size = Math.min(all.size(), c.b("type").equals("daily") ? 5 : 20);
        ObjectNode s =
            obj(
                "id",
                id(),
                "type",
                c.b("type"),
                "subjectId",
                c.b("subjectId"),
                "knowledgeId",
                kid,
                "difficulty",
                c.b("difficulty"),
                "questions",
                all.subList(0, size),
                "createdAt",
                now());
        db.create("practice_sessions", s.path("id").asText(), user, s);
        yield s;
      }
      case "op044" -> {
        ObjectNode session = db.get("practice_sessions", c.path("id"), user);
        session.remove(List.of("lastSeq", "questionAttempts"));
        yield session;
      }
      case "op045" -> {
        String submittedAt = now();
        ObjectNode session = db.get("practice_sessions", c.path("id"), user);
        String requestedAttemptId = b.path("attemptId").asText("");
        if (!requestedAttemptId.isBlank()) {
          ObjectNode prior = db.find("attempts", requestedAttemptId, user).orElse(null);
          if (prior != null) {
            require(
                prior.path("sessionId").asText().equals(session.path("id").asText())
                    && prior.path("questionVersionId").asText().equals(c.b("questionVersionId")),
                "attemptId 不属于当前练习会话");
            yield prior;
          }
        }
        ObjectNode selected = null;
        for (JsonNode x : session.path("questions"))
          if (x.path("versionId").asText().equals(c.b("questionVersionId")))
            selected = (ObjectNode) x;
        require(selected != null, "题目不属于当前练习会话");
        validateAnswer(selected, b.path("answer"));
        ObjectNode duplicate =
            recentAttempt(user, session.path("id").asText(), c.b("questionVersionId"), b.path("answer"));
        if (duplicate != null) yield duplicate;
        ObjectNode stored = catalog.questionVersion(c.b("questionVersionId"));
        // 主观题不再由模型估分：先以未判定状态入库，等学生对照参考答案自评。
        boolean pending = selected.path("kind").asText().equals("text");
        double awarded;
        boolean ok;
        if (pending) {
          awarded = 0;
          ok = false;
        } else {
          ok = correct(stored.path("correctAnswer"), b.path("answer"));
          awarded = ok ? selected.path("maxScore").asDouble() : 0;
        }
        String wrongId = pending ? null : recordOutcome(user, selected, c.b("questionVersionId"), ok);
        // 题库来源（必修课/专业课）：错题归类与作答事件都按它打标。
        String source = sourceOf(selected);
        ObjectNode attempt =
            obj(
                "id",
                requestedAttemptId.isBlank() ? id() : requestedAttemptId,
                "sessionId",
                session.get("id"),
                "questionVersionId",
                c.b("questionVersionId"),
                "answer",
                b.get("answer"),
                "correct",
                ok,
                "score",
                awarded,
                "maxScore",
                selected.get("maxScore"),
                "correctAnswer",
                stored.get("correctAnswer"),
                "explanation",
                stored.get("explanation"),
                "wrongItemId",
                wrongId,
                "createdAt",
                now());
        if (pending) {
          attempt.putNull("correct");
          attempt.putNull("score");
        }
        // 推荐来源只在真正来自推荐组时才写入：契约里的作答响应没有这个字段，
        // 无条件的 null 会被响应校验判为“未定义属性”并导致 500。
        String recommendationId = session.path("recommendationId").asText(null);
        if (recommendationId != null && !recommendationId.isBlank())
          attempt.put("recommendationId", recommendationId);
        metadata.copyQuestionMetadata(attempt, selected);
        attempt.put("questionId", selected.path("id").asText());
        attempt.put("questionKind", selected.path("kind").asText());
        attempt.put("questionDifficulty", selected.path("difficulty").asText());
        attempt.set("durationMs", AttemptMetadata.duration(b.path("durationMs")));
        attempt.set("changed", b.get("changed"));
        attempt.put("viewedExplanation", b.path("viewedExplanation").asBoolean(false));
        boolean answeredBefore = db.list("attempts", user).stream().anyMatch(old ->
            (old.path("questionVersionId").asText().equals(c.b("questionVersionId"))
                || old.path("questionId").asText().equals(stored.path("question").path("id").asText()))
                && recentlyExposed(old.path("createdAt").asText()));
        boolean explanationRequested = db.list("behavior_events", user).stream().anyMatch(view ->
            "server_explanation".equals(view.path("source").asText())
                && c.b("questionVersionId").equals(view.path("itemId").asText())
                && recentlyExposed(view.path("timestamp").asText()));
        attempt.put("independent", !answeredBefore && !explanationRequested && !b.path("viewedExplanation").asBoolean(false));
        attempt.put("origin", session.path("type").asText("practice"));
        attempt.put("submittedAt", submittedAt);
        assignSequence(user, session, attempt);
        db.create("attempts", attempt.path("id").asText(), user, attempt);
        publishAnswerEvent(user, session, selected, attempt, source, b);
        markRecommendationAnswered(user, session.path("recommendationId").asText(""), attempt);
        // 作答已落库：反馈只入队，由后台线程在 200ms 超时内回传，主提交的耗时不受影响。
        if (!pending)
          feedback.reportAsync(user, selected.path("subjectId").asText(),
              selected.path("knowledgeId").asText(), attempt.path("id").asText(),
              attempt.path("seq").asInt(), ok);
        yield attempt;
      }
      case "op146" -> {
        ObjectNode attempt = db.get("attempts", c.path("id"), user);
        String kind = attempt.path("questionKind").asText("");
        require("text".equals(kind), "仅主观题需要自评");
        require(attempt.path("correct").isNull() && attempt.path("score").isNull(), "该题已完成自评");
        require(b.hasNonNull("correct"), "请先判断对错");
        require(b.hasNonNull("score"), "请填写自评得分");
        boolean ok = b.path("correct").asBoolean();
        double max = attempt.path("maxScore").asDouble();
        double score = b.path("score").asDouble();
        require(score >= 0 && score <= max, "自评得分必须在 0 到满分之间");
        require(!ok || score > 0, "判为正确时得分要大于 0");
        ObjectNode stored = catalog.questionVersion(attempt.path("questionVersionId").asText());
        ObjectNode question = catalog.displayQuestion(stored);
        String wrongId = recordOutcome(user, question, attempt.path("questionVersionId").asText(), ok);
        int version = attempt.path("version").asInt(1);
        attempt.put("correct", ok);
        attempt.put("score", score);
        attempt.put("wrongItemId", wrongId);
        attempt.put("version", version + 1);
        db.update("attempts", c.path("id"), user, attempt, version);
        feedback.reportAsync(user, question.path("subjectId").asText(),
            question.path("knowledgeId").asText(), attempt.path("id").asText(),
            attempt.path("seq").asInt(), ok);
        yield attempt;
      }
      case "op046" -> {
        String status = q.has("status") ? c.q("status") : "all";
        String source = q.has("source") ? c.q("source") : "";
        String courseName = q.has("courseName") ? c.q("courseName") : "";
        List<ObjectNode> items = new ArrayList<>();
        for (ObjectNode stored : db.list("wrong_items", user)) {
          ObjectNode w = normalizeWrong(stored);
          if (w.path("removed").asBoolean()) continue;
          if ("pending".equals(status) && !"pending".equals(w.path("status").asText())) continue;
          if ("mastered".equals(status) && !"mastered".equals(w.path("status").asText())) continue;
          if (q.has("subjectId") && !w.path("subjectId").asText().equals(c.q("subjectId"))) continue;
          if (!source.isEmpty() && !w.path("source").asText().equals(source)) continue;
          if (!courseName.isEmpty() && !w.path("courseName").asText().contains(courseName)) continue;
          if (q.has("knowledgeId")
              && !w.path("knowledgeId").asText().equals(c.q("knowledgeId"))) continue;
          items.add(w);
        }
        items.sort(
            (left, right) ->
                right.path("lastAttemptAt").asText().compareTo(left.path("lastAttemptAt").asText()));
        yield page(items, q);
      }
      case "op142" -> {
        ObjectNode w = db.get("wrong_items", c.path("id"), user);
        int v = w.path("version").asInt();
        w.put("removed", true);
        w.put("removedAt", now());
        w.put("version", v + 1);
        db.update("wrong_items", c.path("id"), user, w, v);
        yield normalizeWrong(w);
      }
      case "op143" -> {
        ObjectNode w = normalizeWrong(db.get("wrong_items", c.path("id"), user));
        JsonNode question = w.path("question");
        require(question.hasNonNull("versionId"), "错题缺少题目快照，无法重新作答");
        ObjectNode session =
            obj(
                "id",
                id(),
                "type",
                "special",
                "subjectId",
                question.path("subjectId").asText(),
                "knowledgeId",
                question.hasNonNull("knowledgeId") ? question.get("knowledgeId").asText() : null,
                "difficulty",
                question.hasNonNull("difficulty") ? question.get("difficulty").asText() : null,
                "questions",
                arr(question),
                "createdAt",
                now());
        db.create("practice_sessions", session.path("id").asText(), user, session);
        yield session;
      }
      case "op047" -> {
        ObjectNode w = db.get("wrong_items", c.path("id"), user);
        yield page(
            db.list("attempts", user).stream()
                .filter(
                    x ->
                        x.path("questionVersionId")
                            .asText()
                            .equals(w.path("question").path("versionId").asText()))
                .toList(),
            q);
      }
      case "op048" -> {
        ObjectNode k = catalog.knowledge(c.q("knowledgeId"));
        yield obj(
            "items",
            catalog
                .questions(k.path("subjectId").asText(), c.q("knowledgeId"), c.q("difficulty"))
                .stream()
                .filter(x -> !x.path("id").asText().equals(c.q("questionId")))
                .toList());
      }
      case "op049" -> {
        catalog.subject(c.q("subjectId"));
        ArrayNode items = arr();
        LocalDate since =
            c.q("timeRange").equals("week")
                ? today().minusDays(6)
                : c.q("timeRange").equals("month")
                    ? today().minusDays(29)
                    : LocalDate.of(2000, 1, 1);
        Map<String, int[]> counts = new HashMap<>();
        var snapshots = metadata.snapshots(user);
        for (ObjectNode a : db.list("attempts", user)) {
          if (Instant.parse(a.path("createdAt").asText()).atZone(ZONE).toLocalDate().isBefore(since)) continue;
          JsonNode question = snapshots.resolve(a);
          if (!question.path("subjectId").asText().equals(c.q("subjectId"))) continue;
          int[] count = counts.computeIfAbsent(question.path("knowledgeId").asText(), ignored -> new int[2]);
          count[0]++;
          if (a.path("correct").asBoolean()) count[1]++;
        }
        for (JsonNode k : catalog.subject(c.q("subjectId")).path("nodes")) {
          int[] count = counts.getOrDefault(k.path("id").asText(), new int[2]);
          int n = count[0], ok = count[1];
          items.add(
              obj(
                  "knowledgeId",
                  k.get("id"),
                  "attemptCount",
                  n,
                  "correctCount",
                  ok,
                  "mastery",
                  n == 0 ? null : (double) ok / n));
        }
        ObjectNode progress = obj(
            "subjectId",
            c.q("subjectId"),
            "timeRange",
            c.q("timeRange"),
            "items",
            items,
            "algorithmVersion",
            "empirical-correct-rate-v1");
        knowledgeTracing.applyLegacy(user, c.q("subjectId"), since, today(), op, progress);
        yield progress;
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 为作答或训练记录分配顺序信息，供后续训练序列稳定排序。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param session 当前兼容 HTTP 会话
   * @param attempt 用户作答记录
   */
  private void assignSequence(String user, ObjectNode session, ObjectNode attempt) {
    String sessionId = session.path("id").asText();
    int lastSeq = session.path("lastSeq").asInt();
    ObjectNode counts = session.path("questionAttempts") instanceof ObjectNode existing
        ? existing : obj();
    if (!session.has("lastSeq")) {
      for (ObjectNode previous : db.list("attempts", user)) {
        if (!sessionId.equals(previous.path("sessionId").asText())) continue;
        lastSeq++;
        String question = previous.path("questionVersionId").asText();
        counts.put(question, counts.path(question).asInt() + 1);
      }
    }
    String question = attempt.path("questionVersionId").asText();
    int attemptNo = counts.path(question).asInt() + 1;
    counts.put(question, attemptNo);
    attempt.put("seq", lastSeq + 1);
    attempt.put("attemptNo", attemptNo);
    session.put("lastSeq", lastSeq + 1);
    session.set("questionAttempts", counts);
    db.replace("practice_sessions", sessionId, user, session);
  }

  /**
   * 生成错题记录主键，使同一学生的同一题库同一道题只可能落一条记录。
   *
   * @param user 记录所属学生的 ID
   * @param source 题库来源类型，必修课或专业课
   * @param versionId 题目版本标识
   * @return 稳定的 UUID 主键
   */
  private String wrongKey(String user, String source, String versionId) {
    return UUID.nameUUIDFromBytes(
            (user + "|" + source + "|" + versionId).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  /**
   * 按判分结果维护错题本：答错收录为待复习，答对时把已有错题标记为已掌握。
   *
   * @param user 记录所属学生的 ID
   * @param question 题目快照
   * @param versionId 题目版本标识
   * @param ok 本次是否判定为正确
   * @return 关联的错题记录主键，未命中错题时为 null
   */
  private String recordOutcome(String user, JsonNode question, String versionId, boolean ok) {
    String source = sourceOf(question);
    String wrongId = null;
    if (!ok) {
      ObjectNode wrong = findWrong(user, source, versionId);
      if (wrong == null) {
        wrongId = wrongKey(user, source, versionId);
        db.create("wrong_items", wrongId, user, wrongItem(wrongId, question, 1, "pending", false));
      } else {
        wrongId = wrong.path("id").asText();
        int v = wrong.path("version").asInt();
        wrong.put("attemptCount", wrong.path("attemptCount").asInt(1) + 1);
        wrong.put("lastAttemptAt", now());
        wrong.put("status", "pending");
        wrong.put("mastered", false);
        wrong.put("removed", false);
        wrong.remove("removedAt");
        fillCourse(wrong, question);
        wrong.put("version", v + 1);
        db.update("wrong_items", wrongId, user, wrong, v);
      }
    } else {
      ObjectNode wrong = findWrong(user, source, versionId);
      if (wrong != null) {
        wrongId = wrong.path("id").asText();
        String current =
            wrong.path("status").asText(wrong.path("mastered").asBoolean() ? "mastered" : "pending");
        if (!"mastered".equals(current)) {
          int v = wrong.path("version").asInt();
          wrong.put("status", "mastered");
          wrong.put("mastered", true);
          fillCourse(wrong, question);
          wrong.put("version", v + 1);
          db.update("wrong_items", wrongId, user, wrong, v);
        }
      }
    }
    return wrongId;
  }

  /**
   * 先按确定性主键读取错题，兼容早期使用随机主键的记录。
   *
   * @param user 当前学生 ID
   * @param source 题库来源类型
   * @param versionId 题目版本标识
   * @return 命中的错题记录，未收录时返回 null
   */
  private ObjectNode findWrong(String user, String source, String versionId) {
    Optional<ObjectNode> hit = db.find("wrong_items", wrongKey(user, source, versionId), user);
    if (hit.isPresent()) return hit.get();
    for (ObjectNode x : db.list("wrong_items", user))
      if (x.path("question").path("versionId").asText().equals(versionId)) return x;
    return null;
  }

  /**
   * 组装错题记录，统一携带复习状态、题库来源和课程名称。
   *
   * @param id 错题记录主键
   * @param question 题目快照
   * @param count 累计答错次数
   * @param status 复习状态，pending 待复习或 mastered 已答对
   * @param removed 是否已手动移出错题本
   * @return 待写入的错题记录
   */
  private ObjectNode wrongItem(
      String id, JsonNode question, int count, String status, boolean removed) {
    ObjectNode w =
        obj(
            "id",
            id,
            "question",
            question,
            "attemptCount",
            count,
            "lastAttemptAt",
            now(),
            "mastered",
            "mastered".equals(status),
            "status",
            status,
            "removed",
            removed,
            "knowledgeId",
            question.path("knowledgeId").asText(null),
            "version",
            1);
    fillCourse(w, question);
    return w;
  }

  /**
   * 补齐早期错题记录缺失的字段，保证接口输出稳定且可筛选。
   *
   * @param w 待输出的错题记录
   * @return 补全后的错题记录
   */
  private ObjectNode normalizeWrong(ObjectNode w) {
    String status = w.path("status").asText(w.path("mastered").asBoolean() ? "mastered" : "pending");
    w.put("status", status);
    w.put("mastered", "mastered".equals(status));
    if (!w.has("removed")) w.put("removed", false);
    JsonNode question = w.path("question");
    String subjectId = w.path("subjectId").asText("");
    if (subjectId.isEmpty()) subjectId = question.path("subjectId").asText("");
    w.put("subjectId", subjectId.isEmpty() ? "00000000-0000-4000-8000-000000000000" : subjectId);
    if (w.path("source").asText("").isEmpty()) w.put("source", sourceOf(question));
    if (w.path("courseName").asText("").isEmpty()) w.put("courseName", courseName(question));
    return w;
  }

  /**
   * 写入错题所属科目、课程类型与课程名称。
   *
   * @param w 待写入的错题记录
   * @param question 题目快照
   */
  private void fillCourse(ObjectNode w, JsonNode question) {
    String subjectId = question.path("subjectId").asText("");
    w.put("subjectId", subjectId.isEmpty() ? "00000000-0000-4000-8000-000000000000" : subjectId);
    w.put("source", sourceOf(question));
    w.put("courseName", courseName(question));
  }

  /**
   * 按知识树分类判断题目属于专业课还是必修课。
   *
   * @param question 题目快照
   * @return required 必修课或 professional 专业课
   */
  private String sourceOf(JsonNode question) {
    String subjectId = question.path("subjectId").asText("");
    if (subjectId.isEmpty()) return "required";
    try {
      ObjectNode tree = catalog.subject(subjectId);
      String category = tree.path("category").asText("");
      String examType = tree.path("examType").asText("");
      return "professional".equals(category) || "professional".equals(examType)
          ? "professional"
          : "required";
    } catch (RuntimeException ignored) {
      return "required";
    }
  }

  /**
   * 取知识点名称作为课程名称，缺失时回退到学科下的首个知识点。
   *
   * @param question 题目快照
   * @return 课程名称
   */
  private String courseName(JsonNode question) {
    String knowledgeId = question.path("knowledgeId").asText("");
    try {
      if (!knowledgeId.isEmpty()) {
        String name = catalog.knowledge(knowledgeId).path("name").asText("");
        if (!name.isEmpty()) return name;
      }
      String subjectId = question.path("subjectId").asText("");
      if (!subjectId.isEmpty())
        for (JsonNode node : catalog.subject(subjectId).path("nodes"))
          if (!node.path("name").asText("").isEmpty()) return node.path("name").asText();
    } catch (RuntimeException ignored) {
      // 题库数据缺失时使用通用课程名。
    }
    return "综合练习";
  }

  /**
   * 识别短时间内的同题同答案重复提交，避免双击或网络重试重复计错。
   *
   * @param user 当前学生 ID
   * @param sessionId 练习会话 ID
   * @param versionId 题目版本标识
   * @param answer 本次提交的答案
   * @return 命中的原始作答记录，未命中返回 null
   */
  private ObjectNode recentAttempt(
      String user, String sessionId, String versionId, JsonNode answer) {
    Instant limit = Instant.now().minusSeconds(10);
    for (ObjectNode a : db.list("attempts", user)) {
      if (!sessionId.equals(a.path("sessionId").asText())) continue;
      if (!versionId.equals(a.path("questionVersionId").asText())) continue;
      if (!a.path("answer").equals(answer)) continue;
      if (Instant.parse(a.path("createdAt").asText()).isAfter(limit)) return a;
    }
    return null;
  }

  /**
   * 判题事务内写学习行为 outbox；Kafka 离线时先落库，恢复后由后台任务补发。
   * 对错、难度、知识点、题型均取服务端保存值，不信任前端上报。
   */
  private void publishAnswerEvent(
      String user, ObjectNode session, ObjectNode question, ObjectNode attempt,
      String source, JsonNode body) {
    String attemptId = attempt.path("id").asText();
    ObjectNode event =
        obj(
            "eventId",
            UUID.nameUUIDFromBytes((attemptId + "|answer_submit").getBytes(StandardCharsets.UTF_8))
                .toString(),
            "eventType",
            "answer_submit",
            "userId",
            user,
            "itemId",
            attempt.path("questionVersionId").asText(),
            "itemType",
            "question",
            "timestamp",
            attempt.path("submittedAt").asText(),
            "sessionId",
            session.path("id").asText(),
            "source",
            source,
            "attemptId",
            attemptId,
            "questionId",
            attempt.path("questionId").asText(""),
            "recommendationId",
            attempt.path("recommendationId").asText(null),
            "subjectId",
            attempt.path("subjectId").asText(""),
            "knowledgeId",
            attempt.path("knowledgeId").asText(""),
            "kind",
            attempt.path("questionKind").asText(question.path("kind").asText("")),
            "difficulty",
            attempt.path("questionDifficulty").asText(question.path("difficulty").asText("")),
            "correct",
            attempt.path("correct").asBoolean(),
            "durationMs",
            attempt.path("durationMs").asLong(0),
            "viewedExplanation",
            attempt.path("viewedExplanation").asBoolean(false),
            "independent",
            attempt.path("independent").asBoolean(true),
            "origin",
            attempt.path("origin").asText("practice"),
            "level",
            body.path("level").asInt(0));
    if (!catalog.isLeafKnowledge(attempt.path("subjectId").asText(),
        attempt.path("knowledgeId").asText())) event.put("knowledgeId", "");
    outbox.enqueue(user, "answer_submit", event);
  }

  private boolean recentlyExposed(String timestamp) {
    try {
      return java.time.Instant.parse(timestamp).isAfter(java.time.Instant.now()
          .minusSeconds(Math.max(0, independenceCooldownSeconds)));
    } catch (java.time.format.DateTimeParseException unknown) {
      return true;
    }
  }

  /** 运维重建沿用原始事实和事件标识，完全复用答题事件生产逻辑。 */
  public void replayStoredAnswer(String user, ObjectNode saved) {
    if (!saved.path("correct").isBoolean()) return;
    ObjectNode stored;
    try { stored = catalog.questionVersion(saved.path("questionVersionId").asText()); }
    catch (ApiException missing) { return; }
    ObjectNode question = (ObjectNode) stored.path("question");
    ObjectNode attempt = saved.deepCopy();
    metadata.copyQuestionMetadata(attempt, question);
    attempt.put("questionId", question.path("id").asText());
    attempt.put("questionKind", question.path("kind").asText());
    attempt.put("questionDifficulty", question.path("difficulty").asText());
    if (!attempt.hasNonNull("submittedAt")) attempt.put("submittedAt", attempt.path("createdAt").asText());
    // 旧记录缺少独立性证据时采用保守值，保留作答统计。
    if (!attempt.has("independent")) attempt.put("independent", false);
    ObjectNode session = db.find("practice_sessions", attempt.path("sessionId").asText(), user)
        .orElseGet(() -> obj("id", attempt.path("sessionId").asText()));
    publishAnswerEvent(user, session, question, attempt,
        attempt.path("source").asText("practice"), obj());
  }

  /** 推荐组被作答后标记状态，便于按 recommendationId 追踪闭环。 */
  private void markRecommendationAnswered(String user, String recommendationId, ObjectNode attempt) {
    if (recommendationId == null || recommendationId.isBlank()) return;
    ObjectNode batch = db.find("recommendation_batches", recommendationId, user).orElse(null);
    if (batch == null) return;
    int version = db.version("recommendation_batches", recommendationId, user);
    batch.put("status", "ANSWERED");
    batch.put("answeredAt", now());
    batch.put("attemptId", attempt.path("id").asText());
    batch.put("answeredQuestionVersionId", attempt.path("questionVersionId").asText());
    batch.put("version", version + 1);
    db.update("recommendation_batches", recommendationId, user, batch, version);
  }
}
