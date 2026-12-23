/**
 * 文件说明：公共学习目录业务服务，读取院校专业、课程、教材、知识点和题目等数据，查询缓存由 Mapper 层统一处理。
 */
package com.kaoyan.ai.service.catalog.impl;

import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.catalog.ProgramSearchService;
import com.kaoyan.ai.service.catalog.SchoolRecommendations;
import com.kaoyan.ai.service.catalog.ProfessionalCategories;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.catalog.ProgramQueryRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.text.Collator;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * 公共学习目录业务服务，读取院校专业、课程、教材、知识点和题目等数据，查询缓存由 Mapper 层统一处理。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code ProgramQueryRepository programs}。</p>
 */
@Service("catalogService")
public class CatalogServiceImpl implements CatalogService {
  private final RecordRepository db;
  private final ProgramQueryRepository programs;
  private final ProgramSearchService programSearch;
  /**
   * 模型为知识点生成的考点速记，键为 knowledgeId:type；仅保存在服务进程内，重启后按需重新生成。
   */
  private final Map<String, String> pointNotes = new ConcurrentHashMap<>();

  /**
   * 创建CatalogService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param programs 院校专业查询仓储
   * @param programSearch 关键词搜索服务
   */
  public CatalogServiceImpl(
      RecordRepository db, ProgramQueryRepository programs, ProgramSearchService programSearch) { // 初始化CatalogService，保存依赖或初始数据。
    this.db = db;
    this.programs = programs;
    this.programSearch = programSearch;
  }

  /**
   * 给学科补上参考书的书名与版本，供专业课页面直接展示；书目缺失时跳过，不影响学科列表返回。
   *
   * @param subject 学科配置记录
   * @return 附带 books 字段的学科副本
   */
  private ObjectNode withBooks(ObjectNode subject) { // 给学科补上参考书的书名与版本，供专业课页面直接展示。
    ObjectNode out = subject.deepCopy();
    ArrayNode books = arr();
    for (JsonNode id : subject.path("bookIds")) {
      try {
        ObjectNode book = db.publicGet("books", id.asText());
        books.add(
            obj(
                "id", book.path("id").asText(),
                "title", book.path("title").asText(),
                "edition", book.path("edition").asText()));
      } catch (RuntimeException ignored) {
        // 书目记录被清理时仍保留学科配置可用。
      }
    }
    out.set("books", books);
    return out;
  }

  /**
   * 读取当前大纲中该专业类别包含的共享科目，过滤掉旧版本已移除的科目记录。
   *
   * @param discipline 专业类别标识
   * @return 按配置顺序排列的学科列表
   */
  public List<ObjectNode> disciplineSubjects(String discipline) {
    Set<String> active = ProfessionalCategories.subjectIds(discipline);
    return records("subjects").stream()
        .filter(
            x ->
                x.path("scope").asText().equals("discipline")
                    && x.path("discipline").asText().equals(discipline)
                    && active.contains(x.path("id").asText()))
        .sorted(Comparator.comparingInt(x -> x.path("order").asInt()))
        .map(this::withBooks)
        .toList();
  }

  /**
   * 查询缓存统一由 Mapper 拦截器处理，避免业务层出现两套不一致的缓存键。
   * 读取指定公共目录表的全部公开记录，缓存由 Mapper 查询拦截器统一处理。
   *
   * @param table 白名单业务表名
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> records(String table) { // 查询缓存统一由 Mapper 拦截器处理，避免业务层出现两套不一致的缓存键。
    return db.list(table, "public");
  }

  /**
   * 根据公开资源 ID 取得院校专业快照，缺失时返回资源不存在。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode program(String id) { // 根据公开资源 ID 取得院校专业快照，缺失时返回资源不存在。
    return cachedPublicGet("programs", id);
  }

  /**
   * 封装公开资源读取入口，复用仓储查询及统一 Mapper 缓存而不另设业务缓存。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode cachedPublicGet(String table, String id) { // 封装公开资源读取入口，复用仓储查询及统一 Mapper 缓存而不另设业务缓存。
    return db.publicGet(table, id);
  }

  /**
   * 记录模型为某个知识点生成的考点速记，供考点列表在讲解生成后直接复用。
   *
   * @param knowledgeId 知识点标识
   * @param type 考点类型，与前端「高频考点 / 易错点 / 背诵点」一致
   * @param content 模型生成的速记内容，空值时忽略
   */
  public void rememberPointNote(String knowledgeId, String type, String content) { // 记录模型为某个知识点生成的考点速记，供考点列表在讲解生成后直接复用。
    if (knowledgeId == null || knowledgeId.isBlank()) return;
    if (content == null || content.isBlank()) return;
    pointNotes.put(knowledgeId + ":" + type, content);
  }

  /**
   * 读取已生成的考点速记；没有生成过时返回 null，由调用方回退到通用提示。
   *
   * @param knowledgeId 知识点标识
   * @param type 考点类型
   * @return 速记内容或 null
   */
  public String pointNote(String knowledgeId, String type) { // 读取已生成的考点速记。
    return pointNotes.get(knowledgeId + ":" + type);
  }

  /**
   * 读取考点速记，未生成过时回退到通用复习提示，保证考点列表始终有内容。
   *
   * @param knowledgeId 知识点标识
   * @param type 考点类型
   * @return 速记内容或通用提示
   */
  private String pointContent(String knowledgeId, String type) { // 读取考点速记，未生成过时回退到通用复习提示，保证考点列表始终有内容。
    String generated = pointNote(knowledgeId, type);
    return generated == null ? "结合课程资料复习定义、条件、典型题和常见误区。" : generated;
  }

  /**
   * 在公开知识树中查找指定科目的树，找不到时返回资源不存在。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode subject(String id) { // 在公开知识树中查找指定科目的树，找不到时返回资源不存在。
    ObjectNode merged = null;
    ArrayNode nodes = arr();
    // 同一 subjectId 下可能并存多份历史知识树（如 math1:2027 与考研大纲 2026/2027），
    // 节点 ID 相同但版本不同；按 ID 去重只保留首次出现的节点，避免同一知识点被重复统计。
    Set<String> seen = new HashSet<>();
    for (ObjectNode t : records("knowledge_trees")) {
      if (!t.path("subjectId").asText().equals(id)) continue;
      if (merged == null) merged = t.deepCopy();
      for (JsonNode n : t.path("nodes")) {
        if (seen.add(n.path("id").asText())) nodes.add(n.deepCopy());
      }
    }
    if (merged == null) throw ApiException.missing();
    merged.set("nodes", nodes);
    return merged;
  }

  /**
   * 列出已配置知识树的可练习科目，供学习工作台的学科下拉按公共课/专业课分组展示。
   * 公共课只有知识树没有 subjects 记录，这里按固定 ID 补齐名称；叶子数按去重后的知识点计算。
   *
   * @return items 为科目数组，每项含 subjectId、name、group、leafCount
   */
  public ObjectNode subjectOptions() {
    Map<String, ObjectNode> subjectRecords = new HashMap<>();
    for (ObjectNode s : records("subjects")) subjectRecords.put(s.path("id").asText(), s);
    Map<String, Set<String>> nodeIds = new LinkedHashMap<>();
    Map<String, Set<String>> parentIds = new HashMap<>();
    for (ObjectNode tree : records("knowledge_trees")) {
      String subjectId = tree.path("subjectId").asText();
      if (subjectId.isBlank()) continue;
      Set<String> ids = nodeIds.computeIfAbsent(subjectId, key -> new LinkedHashSet<>());
      Set<String> parents = parentIds.computeIfAbsent(subjectId, key -> new HashSet<>());
      for (JsonNode n : tree.path("nodes")) {
        String nodeId = n.path("id").asText();
        if (!nodeId.isBlank()) ids.add(nodeId);
        if (n.hasNonNull("parentId")) parents.add(n.path("parentId").asText());
      }
    }
    Map<String, String> publicNames = new LinkedHashMap<>();
    publicNames.put("30000000-0000-4000-8000-000000000001", "数学一");
    publicNames.put("30000000-0000-4000-8000-000000000002", "英语");
    publicNames.put("30000000-0000-4000-8000-000000000003", "政治");
    List<String> publicOrder = new ArrayList<>(publicNames.keySet());
    List<ObjectNode> publicItems = new ArrayList<>();
    List<ObjectNode> professionalItems = new ArrayList<>();
    for (String subjectId : nodeIds.keySet()) {
      Set<String> parents = parentIds.getOrDefault(subjectId, Set.of());
      long leafCount = nodeIds.get(subjectId).stream().filter(id -> !parents.contains(id)).count();
      if (leafCount == 0) continue;
      boolean isPublic = publicNames.containsKey(subjectId);
      String name = isPublic
          ? publicNames.get(subjectId)
          : subjectRecords.containsKey(subjectId)
              ? subjectRecords.get(subjectId).path("name").asText(subjectId)
              : subjectId;
      ObjectNode item = obj(
          "subjectId", subjectId,
          "name", name,
          "group", isPublic ? "public" : "professional",
          "leafCount", (int) leafCount);
      if (isPublic) publicItems.add(item);
      else professionalItems.add(item);
    }
    publicItems.sort(Comparator.comparingInt(item -> publicOrder.indexOf(item.path("subjectId").asText())));
    Collator collator = Collator.getInstance(Locale.CHINA);
    professionalItems.sort((a, b) -> collator.compare(a.path("name").asText(), b.path("name").asText()));
    ArrayNode items = arr();
    publicItems.forEach(items::add);
    professionalItems.forEach(items::add);
    return obj("items", items);
  }

  /**
   * 遍历公开知识树查找知识点，返回与标识匹配的节点。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode knowledge(String id) { // 遍历公开知识树查找知识点，返回与标识匹配的节点。
    for (ObjectNode t : records("knowledge_trees"))
      for (JsonNode n : t.path("nodes"))
        if (n.path("id").asText().equals(id)) return (ObjectNode) n;
    throw ApiException.missing();
  }

  /**
   * 读取指定版本的公开题目记录，供练习、评分和证据快照使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode questionVersion(String id) { // 读取指定版本的公开题目记录，供练习、评分和证据快照使用。
    try {
      return cachedPublicGet("questions", id);
    } catch (ApiException missing) {
      // 题库导入时记录主键与题目版本号可能不同，回退按 payload.question.versionId 匹配。
      for (ObjectNode record : records("questions")) {
        if (id != null && id.equals(record.path("question").path("versionId").asText())) {
          return record;
        }
      }
      throw missing;
    }
  }

  /**
   * 复制可展示题目并补齐规范化难度等字段，构造不包含评分私有信息的题目视图。
   *
   * @param stored 持久化题目或业务记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode displayQuestion(JsonNode stored) { // 复制可展示题目并补齐规范化难度等字段，构造不包含评分私有信息的题目视图。
    ObjectNode question = (ObjectNode) stored.path("question").deepCopy();
    if (!question.hasNonNull("difficultyGrade"))
      question.set("difficultyGrade", CatalogService.difficultyGrade(question.path("difficulty").asText()));
    return question;
  }

  /**
   * 把中英文难度文本转换为 easy、medium 或 hard，无法识别时返回 null。
   *
   * @param text 待解析、展示或校验的文本
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  

  /**
   * 按科目、可选知识点及难度筛选题目，返回匹配的题目快照列表。
   *
   * @param subject 学习科目标识
   * @param knowledge 可选知识点筛选条件
   * @param difficulty 可选题目难度条件
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public boolean isLeafKnowledge(String subject, String knowledge) { // 按科目、可选知识点及难度筛选题目，返回匹配的题目快照列表。
    if (knowledge == null || knowledge.isBlank()) return false;
    JsonNode tree;
    try { tree = subject(subject); } catch (ApiException e) { return false; }
    boolean found = false;
    for (JsonNode node : tree.path("nodes")) {
      if (knowledge.equals(node.path("parentId").asText())) return false;
      if (knowledge.equals(node.path("id").asText())) found = true;
    }
    return found;
  }

  public List<ObjectNode> questions(String subject, String knowledge, String difficulty) { // 按科目、知识点和难度筛选已发布题目并转换为展示数据。
    return records("questions").stream()
        .filter(q -> "published".equals(q.path("status").asText("published")))
        .filter(q -> !q.path("published").isBoolean() || q.path("published").asBoolean())
        .filter(q -> "published".equals(q.path("question").path("status").asText("published")))
        .filter(q -> q.path("question").path("subjectId").asText().equals(subject))
        .filter(
            q ->
                knowledge == null
                    || knowledge.isEmpty()
                    || q.path("question").path("knowledgeId").asText().equals(knowledge))
        .filter(
            q ->
                difficulty == null
                    || difficulty.isEmpty()
                    || q.path("question").path("difficulty").asText().equals(difficulty)
                    || difficulty.equals(grade(q.path("question"))))
        .map(this::displayQuestion)
        .toList();
  }

  /**
   * 优先读取规范难度字段，否则根据原始难度文本进行转换。
   *
   * @param question 题目数据或评分快照
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String grade(JsonNode question) { // 优先读取规范难度字段，否则根据原始难度文本进行转换。
    if (question.hasNonNull("difficultyGrade")) return question.path("difficultyGrade").asText();
    JsonNode grade = CatalogService.difficultyGrade(question.path("difficulty").asText());
    return grade == null ? "" : grade.asText();
  }

  /**
   * 核对院校快照年份，组织可用指标、缺失项和原始证据，避免跨年份混用数据。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param year 目录或历史证据所属年份
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode facts(String id, int year) { // 核对院校快照年份，组织可用指标、缺失项和原始证据，避免跨年份混用数据。
    ObjectNode p = program(id);
    require(p.path("year").asInt() == year, "该院校快照不属于所选年份");
    ArrayNode metrics = arr(), missing = arr();
    for (String k : List.of("scoreLine", "enrollment", "admissionRatio")) {
      JsonNode value = p.get(k);
      if (value.isNull()) missing.add(k);
      metrics.add(
          obj(
              "type",
              k,
              "year",
              year,
              "value",
              value,
              "unit",
              k.equals("scoreLine") ? "points" : k.equals("enrollment") ? "persons" : "ratio",
              "sources",
              p.get("sources")));
    }
    return obj("program", p, "metrics", metrics, "missingFields", missing);
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    JsonNode q = c.query(), b = c.body();
    return switch (op) {
      case "schoolOptions" -> programs.options(q);
      case "op019" -> programSearch.search(q);
      case "op020" -> {
        var data = programs.recommendationData(b.path("year").asInt(),
            SchoolRecommendations.candidateMajors(b), SchoolRecommendations.candidateCodes(b), SchoolRecommendations.candidateRegions(b));
        yield SchoolRecommendations.recommend(b, data.programs(), data.originals());
      }
      case "op021" -> {
        ObjectNode f = facts(c.path("id"), q.path("year").asInt());
        if (q.has("metricTypes")) {
          ArrayNode filtered = arr();
          for (JsonNode x : f.path("metrics"))
            for (JsonNode k : q.path("metricTypes"))
              if (k.asText().equals(x.path("type").asText())) filtered.add(x);
          f.set("metrics", filtered);
        }
        yield f;
      }
      case "op022" -> {
        require(!b.has("estimatedScore") || b.path("estimatedScore").asDouble() <= b.path("scoreScale").asInt(500),
            "预估分不能超过所选总分制");
        ArrayNode f = arr();
        List<ObjectNode> selected = new ArrayList<>();
        for (JsonNode id : b.path("programIds")) selected.add(facts(id.asText(), c.integer("year")));
        var data = programs.recommendationData(c.integer("year"), selected.stream()
            .map(row -> row.path("program").path("major").asText()).distinct().toList(), List.of());
        for (ObjectNode fact : selected) {
          fact.set("analysis", SchoolRecommendations.analyze(b, (ObjectNode) fact.path("program"), data.programs(), data.originals()));
          f.add(fact);
        }
        yield obj("year", c.integer("year"), "programs", f);
      }
      case "op024" -> db.get("evaluations", c.path("id"), c.user());
      case "op025" -> {
        String key = c.q("subject") + ":" + c.q("examType") + ":" + c.q("year");
        ObjectNode tree = db.find("knowledge_trees", key, "public").orElseGet(() ->
            records("knowledge_trees").stream()
                .filter(t -> t.path("examType").asText().equals(c.q("examType"))
                    && t.path("year").asInt() == c.query().path("year").asInt()
                    && (t.path("category").asText().equals(c.q("subject"))
                        || (c.q("subject").equals("politics") && t.path("category").asText().equals("public")
                            && t.path("subjectId").asText().equals("30000000-0000-4000-8000-000000000003"))))
                .findFirst().orElseThrow(ApiException::missing)).deepCopy();
        if (!tree.has("sources")) tree.set("sources", arr());
        if (tree.path("category").asText().equals("public")) {
          for (JsonNode node : tree.path("nodes")) {
            ((ObjectNode) node).put("depth", Math.max(0, node.path("depth").asInt() - 1));
          }
        }
        yield publicTree(tree);
      }
      case "op027" -> {
        Map<String, JsonNode> points = new LinkedHashMap<>();
        String type = c.q("type");
        for (ObjectNode t : records("knowledge_trees"))
          if (t.path("category").asText().equals(c.q("subject")))
            for (JsonNode n : t.path("nodes"))
              points.putIfAbsent(
                  n.path("id").asText(),
                  obj(
                      "knowledgeId",
                      n.get("id"),
                      "title",
                      n.get("name"),
                      "type",
                      type,
                      "content",
                      pointContent(n.path("id").asText(), type),
                      "sources",
                      t.get("sources")));
        yield obj("items", points.values());
      }
      case "op031" -> {
        String discipline = c.q("discipline");
        // 兼容旧客户端传 programId，但它只用于复核分类，不参与知识体系筛选。
        if (!c.q("programId").isBlank())
          require(discipline.equals(ProfessionalCategories.classify(program(c.q("programId")))), "报考专业与知识类别不匹配");
        yield obj("items", disciplineSubjects(discipline));
      }
      case "op032" -> {
        ObjectNode tree = subject(c.q("subjectId"));
        // 未指定参考书版本时按该学科现有知识树加载；指定了才校验版本。
        require(
            c.q("bookEdition").isBlank()
                || tree.path("edition").asText().equals(c.q("bookEdition")),
            "参考书版本不匹配");
        yield publicTree(tree);
      }
      case "op149" -> subjectOptions();
      case "op034" ->
          page(
              questions(c.q("subjectId"), c.q("knowledgeId"), null).stream()
                  .filter(
                      x ->
                          !q.has("year")
                              || questionVersion(x.path("versionId").asText()).path("year").asInt()
                                  == q.path("year").asInt())
                  .toList(),
              q);
      case "op057" -> {
        ObjectNode out =
            page(
                records("papers").stream()
                    .filter(
                        x ->
                            x.path("paper").path("subject").asText().equals(c.q("subject"))
                                && (c.q("discipline").isBlank()
                                    || x.path("paper").path("discipline").asText().equals(c.q("discipline")))
                                && (x.path("paper").path("examType").asText().equals(c.q("examType"))
                                    || (c.q("examType").equals("自编模拟卷")
                                        && (x.path("paper").path("title").asText().contains("模拟卷")
                                            || x.path("paper").path("title").asText().contains("练习卷")))))
                    .map(x -> (ObjectNode) x.path("paper"))
                    .filter(x -> !q.has("year") || x.path("year").asInt() == q.path("year").asInt())
                    .toList(),
                q);
        out.set("activeSessions", activeSessions(c.user()));
        yield out;
      }
      case "op070" -> {
        program(c.q("programId"));
        yield obj(
            "type",
            c.q("type"),
            "programId",
            c.q("programId"),
            "title",
            c.q("type").equals("etiquette") ? "复试礼仪" : "复试流程",
            "content",
            c.q("type").equals("etiquette")
                ? "提前到场，仪表整洁；倾听问题，回答条理清晰；不确定时坦诚说明；结束时礼貌致谢。"
                : "核对院校官方通知与材料要求，按通知参加资格审核、专业面试和外语测试；具体安排以院校通知为准。",
            "sources",
            arr());
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 汇总当前用户尚未到期的进行中模考，供试卷列表展示继续考试入口。
   *
   * @param uid 当前用户标识；为空时不返回任何会话
   * @return 按开始时间倒序排列的进行中会话摘要
   */
  private ArrayNode activeSessions(String uid) {
    if (uid == null) return arr();
    Instant now = Instant.now();
    List<ObjectNode> sessions = new ArrayList<>();
    for (ObjectNode session : db.list("exam_sessions", uid)) {
      if (!session.path("status").asText().equals("in_progress")) continue;
      String deadline = session.path("deadlineAt").asText();
      if (deadline.isBlank() || !Instant.parse(deadline).isAfter(now)) continue;
      ObjectNode stored;
      try {
        stored = db.publicGet("papers", session.path("paperVersionId").asText());
      } catch (RuntimeException missingPaper) {
        continue;
      }
      JsonNode paper = stored.path("paper");
      int answered = 0;
      for (JsonNode answer : session.path("answers"))
        if (answer.hasNonNull("answer")) answered += 1;
      sessions.add(
          obj(
              "id",
              session.path("id").asText(),
              "paperVersionId",
              session.path("paperVersionId").asText(),
              "title",
              paper.path("title").asText(),
              "subject",
              paper.path("subject").asText(),
              "examType",
              paper.path("examType").asText(),
              "startedAt",
              session.path("startedAt").asText(),
              "deadlineAt",
              deadline,
              "questionCount",
              session.path("questions").size(),
              "answeredCount",
              answered));
    }
    sessions.sort(
        Comparator.comparing(
                (ObjectNode session) -> Instant.parse(session.path("startedAt").asText()))
            .reversed());
    ArrayNode out = arr();
    sessions.forEach(out::add);
    return out;
  }

  /**
   * 复制知识树并输出规范化学习节点，移除不应直接作为顶层展示的字段。
   *
   * @param t 参与处理的题目、任务或目录记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode publicTree(ObjectNode t) { // 复制知识树并输出规范化学习节点，移除不应直接作为顶层展示的字段。
    ObjectNode out = t.deepCopy();
    out.remove("category");
    ArrayNode nodes = MAPPER.createArrayNode();
    for (ObjectNode node : learningNodes(t)) {
      ObjectNode item = MAPPER.createObjectNode();
      item.set("id", node.get("id"));
      item.set("parentId", node.path("parentId").asText("").isBlank() ? null : node.get("parentId"));
      item.set("name", node.get("name"));
      item.set("depth", node.get("depth"));
      item.put("order", node.path("order").asInt(0));
      item.set("subjectId", node.get("subjectId"));
      nodes.add(item);
    }
    out.set("nodes", nodes);
    return out;
  }

  /**
   * 规范化知识点集合及先修关系，处理无效或循环引用，供学习和模型输入共用。
   *
   * @param tree 科目知识树数据
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> learningNodes(JsonNode tree) { // 规范化知识点集合及先修关系，处理无效或循环引用，供学习和模型输入共用。
    Map<String, ObjectNode> nodes = new LinkedHashMap<>();
    for (JsonNode item : tree.path("nodes")) {
      ObjectNode node = item.deepCopy();
      nodes.put(node.path("id").asText(), node);
    }
    Map<String, Set<String>> edges = new LinkedHashMap<>();
    for (var entry : nodes.entrySet()) {
      String id = entry.getKey();
      Set<String> prerequisites = new LinkedHashSet<>();
      for (JsonNode prerequisite : entry.getValue().path("prerequisiteIds")) {
        String target = prerequisite.asText();
        if (!id.equals(target) && nodes.containsKey(target)
            && !reaches(target, id, edges, new HashSet<>())) prerequisites.add(target);
      }
      edges.put(id, prerequisites);
    }
    for (var entry : nodes.entrySet()) {
      ObjectNode node = entry.getValue();
      node.set("prerequisiteIds", MAPPER.valueToTree(edges.get(entry.getKey())));
      if (!node.hasNonNull("level")) node.put("level", node.path("depth").asInt() + 1);
    }
    return List.copyOf(nodes.values());
  }

  /**
   * 沿先修关系深度遍历并记录已访问节点，检查可达性以避免形成循环依赖。
   *
   * @param from 统计或筛选的起始日期
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @param edges 知识点先修关系邻接表
   * @param visited 已遍历节点集合，防止循环访问
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean reaches(String from, String target, Map<String, Set<String>> edges, Set<String> visited) { // 沿先修关系深度遍历并记录已访问节点，检查可达性以避免形成循环依赖。
    if (from.equals(target)) return true;
    if (!visited.add(from)) return false;
    for (String prerequisite : edges.getOrDefault(from, Set.of()))
      if (reaches(prerequisite, target, edges, visited)) return true;
    return false;
  }
}
