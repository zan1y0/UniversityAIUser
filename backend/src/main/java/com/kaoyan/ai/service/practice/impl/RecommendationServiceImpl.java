/**
 * 文件说明：把 Flink 的推荐依据映射为真实题库题目，生成可追踪的推荐组。
 */
package com.kaoyan.ai.service.practice.impl;

import com.kaoyan.ai.service.practice.RecommendationService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.analytics.LearningEventOutbox;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * 推荐只使用 Flink 已处理的结果；若 Flink 尚未处理本次作答，则返回 pending，
 * 避免把上一轮推荐误当成本次作答后的结果。
 */
@Service("recommendationService")
public class RecommendationServiceImpl implements RecommendationService {
  private static final int DEFAULT_LIMIT = 3;
  private static final int MAX_LIMIT = 3;

  private final RecordRepository db;
  private final CatalogService catalog;
  private final LearningEventOutbox outbox;

  public RecommendationServiceImpl(RecordRepository db, CatalogService catalog, LearningEventOutbox outbox) { // 初始化RecommendationService，保存依赖或初始数据。
    this.db = db;
    this.catalog = catalog;
    this.outbox = outbox;
  }

  /** op144：取推荐题组；带 attemptId 时先确认 Flink 已处理该作答。 */
  public ObjectNode recommendations(
      String user, String subjectId, String knowledgeId, String kind, String attemptId, int requestedLimit) { // op144：取推荐题组。
    if (isBlank(attemptId)) attemptId = null;
    int limit = Math.max(1, Math.min(MAX_LIMIT, requestedLimit <= 0 ? DEFAULT_LIMIT : requestedLimit));
    ObjectNode attempt = null;
    if (attemptId != null && !attemptId.isBlank()) {
      attempt = db.find("attempts", attemptId, user).orElse(null);
      if (attempt == null) throw ApiException.missing();
      if (isBlank(subjectId)) subjectId = attempt.path("subjectId").asText("");
      if (isBlank(knowledgeId)) knowledgeId = attempt.path("knowledgeId").asText("");
      if (isBlank(kind)) kind = attempt.path("questionKind").asText("");
    }
    if (isBlank(subjectId)) subjectId = latestSubject(user);
    if (isBlank(subjectId)) throw new ApiException(422, "VALIDATION_FAILED", "缺少科目，无法推荐");

    ObjectNode state = findState(user, subjectId, knowledgeId, kind);
    if (attempt != null && !catalog.isLeafKnowledge(subjectId, knowledgeId)) {
      return obj("pending", false, "ready", true, "attemptId", attemptId,
          "reason", "本题缺少可靠的叶子知识点，暂无法精确推荐", "items", arr());
    }
    if (attempt != null && (state == null || !processed(state, attemptId))) {
      return obj(
          "pending", true,
          "ready", false,
          "attemptId", attemptId,
          "reason", "正在更新推荐",
          "retryAfterMs", 800,
          "items", arr(),
          "subjectId", subjectId,
          "knowledgeId", knowledgeId);
    }

    String effectiveKnowledge =
        !isBlank(knowledgeId) ? knowledgeId : state == null ? "" : state.path("knowledgeId").asText("");
    String effectiveKind = !isBlank(kind) ? kind : state == null ? "" : state.path("kind").asText("");
    int level = state == null ? 1 : state.path("level").asInt(1);
    String target =
        state == null || state.path("targetDifficulty").asText("").isBlank()
            ? "easy"
            : state.path("targetDifficulty").asText();
    String reason =
        state == null || state.path("reason").asText("").isBlank()
            ? "入门练习"
            : state.path("reason").asText();

    List<ObjectNode> picked = new ArrayList<>();
    Set<String> used = new LinkedHashSet<>();
    // 题库允许同一题干存在多个版本（例如 2024 真题与 2027 平台自编重合），
    // 推荐组内按题干去重，避免同一道题在一组里出现两次。
    Set<String> usedStems = new LinkedHashSet<>();
    Set<String> attempted = attemptedVersions(user);
    String excludeVersion = attempt == null ? "" : attempt.path("questionVersionId").asText("");

    if (attempt != null) {
      used.add("q:" + attempt.path("questionId").asText());
      try {
        String originalStem = catalog.questionVersion(excludeVersion).path("question").path("stem").asText().strip();
        if (!originalStem.isBlank()) usedStems.add(originalStem);
      } catch (ApiException ignored) { /* 原版本已下架时仍按版本和题目 ID 排除。 */ }
    }

    // 第一优先：同科目 + 同叶子知识点 + 同题型 + 目标难度。
    pick(picked, used, usedStems, catalog.questions(subjectId, effectiveKnowledge, target), effectiveKind, excludeVersion, attempted, false, limit);
    // 候选不足：保留知识点和难度，放宽题型，并在理由中说明。
    boolean relaxedKind = false;
    if (picked.size() < limit) {
      int before = picked.size();
      pick(picked, used, usedStems, catalog.questions(subjectId, effectiveKnowledge, target), "", excludeVersion, attempted, false, limit);
      relaxedKind = picked.size() > before;
    }
    // 仍不足：相邻叶子知识点题目单独标为“相关练习”。
    boolean related = false;
    if (picked.size() < limit) {
      int before = picked.size();
      for (String sibling : adjacentLeaves(subjectId, effectiveKnowledge)) {
        pick(picked, used, usedStems, catalog.questions(subjectId, sibling, target), effectiveKind, excludeVersion, attempted, true, limit);
        if (picked.size() >= limit) break;
      }
      related = picked.size() > before;
    }
    // 无历史的新用户只取基础题。有明确叶子和目标难度时保持匹配约束。
    if (picked.isEmpty() && state == null && isBlank(effectiveKnowledge)) {
      pick(picked, used, usedStems, catalog.questions(subjectId, "", "easy"), effectiveKind,
          excludeVersion, attempted, false, limit);
    }

    String finalReason = reason;
    if (relaxedKind && !picked.isEmpty()) finalReason = reason + "（同知识点同题型不足，已放宽题型）";
    if (related && !picked.isEmpty()) finalReason = finalReason + "（含相关知识点练习）";
    if (picked.isEmpty()) finalReason = "该知识点暂无可用题目，可先练习其他知识点";

    String batchId = id();
    String knowledgeName = knowledgeName(effectiveKnowledge);
    ArrayNode items = arr();
    for (ObjectNode q : picked) {
      ObjectNode item = obj();
      item.put("id", q.path("id").asText());
      item.put("versionId", q.path("versionId").asText());
      item.put("stem", q.path("stem").asText());
      item.set("options", q.path("options").deepCopy());
      item.put("kind", q.path("kind").asText());
      item.put("difficulty", q.path("difficulty").asText());
      item.put("difficultyGrade", q.path("difficultyGrade").asText(""));
      item.put("maxScore", q.path("maxScore").asDouble(2));
      item.set("sources", q.path("sources").deepCopy());
      item.put("knowledgeVersion", q.path("knowledgeVersion").asInt(1));
      item.put("knowledgeId", q.path("knowledgeId").asText(""));
      item.put("subjectId", q.path("subjectId").asText(""));
      item.put("knowledgeName", knowledgeName(q.path("knowledgeId").asText("")));
      item.put("related", q.path("_related").asBoolean(false));
      item.put("reason", finalReason);
      items.add(item);
    }
    boolean pending = attempt != null && !processed(state, attemptId);
    ObjectNode batch =
        obj(
            "id", batchId,
            "attemptId", attemptId == null ? null : attemptId,
            "subjectId", subjectId,
            "knowledgeId", effectiveKnowledge,
            "knowledgeName", knowledgeName,
            "kind", effectiveKind,
            "level", level,
            "targetDifficulty", target,
            "reason", finalReason,
            "items", items,
            "status", "ISSUED",
            "createdAt", now());
    db.create("recommendation_batches", batchId, user, batch);

    return obj(
        "stats", state == null ? obj() : state.path("stats"),
        "flinkProcessedAt", state == null ? null : state.path("flinkProcessedAt"),
        "recommendationId", batchId,
        "attemptId", attemptId == null ? null : attemptId,
        "pending", pending,
        "ready", !pending,
        "subjectId", subjectId,
        "knowledgeId", effectiveKnowledge,
        "knowledgeName", knowledgeName,
        "kind", effectiveKind,
        "level", level,
        "targetDifficulty", target,
        "reason", finalReason,
        "items", items,
        "stateVersion", state == null ? 0 : state.path("version").asInt(0),
        "updatedAt", state == null ? null : state.path("updatedAt").asText(null),
        "generatedAt", now());
  }

  /** op147：把一次推荐组变成可作答的练习会话，继续复用 op045 判题与错题入本。 */
  public ObjectNode start(String user, String batchId) { // op147：把一次推荐组变成可作答的练习会话，继续复用 op045 判题与错题入本。
    ObjectNode batch = db.get("recommendation_batches", batchId, user);
    JsonNode items = batch.path("items");
    require(items.isArray() && !items.isEmpty(), "推荐组没有可练习的题目");
    String sessionId = id();
    ArrayNode questions = arr();
    for (JsonNode item : items) {
      boolean stillAvailable = catalog.questions(batch.path("subjectId").asText(), null, null).stream()
          .anyMatch(q -> q.path("versionId").asText().equals(item.path("versionId").asText()));
      require(stillAvailable, "推荐题目已下架，请刷新推荐");
      // 推荐组的展示字段（reason/related/knowledgeName）不能混入题目快照，
      // 否则错题本等按题目契约校验的接口会拒绝响应。
      ObjectNode question =
          obj(
              "id", item.path("id").asText(),
              "versionId", item.path("versionId").asText(),
              "subjectId", item.path("subjectId").asText(""),
              "knowledgeId", item.path("knowledgeId").asText(""),
              "knowledgeVersion", item.path("knowledgeVersion").asInt(1),
              "kind", item.path("kind").asText(),
              "stem", item.path("stem").asText(),
              "options", item.path("options").deepCopy(),
              "difficulty", item.path("difficulty").asText(),
              "maxScore", item.path("maxScore").asDouble(2),
              "sources", item.path("sources").deepCopy());
      questions.add(question);
    }
    ObjectNode session =
        obj(
            "id", sessionId,
            "type", "special",
            "subjectId", batch.path("subjectId").asText(""),
            // 推荐批次可能没有明确知识点（例如入门推荐），空串会违反 PracticeSession.knowledgeId 的 UUID 契约。
            "knowledgeId",
            batch.path("knowledgeId").asText("").isBlank() ? null : batch.path("knowledgeId").asText(),
            "difficulty", batch.path("targetDifficulty").asText("easy"),
            "recommendationId", batchId,
            "questions", questions,
            "createdAt", now());
    db.create("practice_sessions", sessionId, user, session);
    int version = db.version("recommendation_batches", batchId, user);
    batch.put("version", version + 1);
    batch.put("status", "STARTED");
    batch.put("sessionId", sessionId);
    db.update("recommendation_batches", batchId, user, batch, version);
    return session;
  }

  /** op145：只查状态，不创建推荐组，供前端有界重试。 */
  public ObjectNode status(String user, String subjectId, String knowledgeId, String kind, String attemptId) { // op145：只查状态，不创建推荐组，供前端有界重试。
    if (isBlank(attemptId)) attemptId = null;
    ObjectNode attempt = null;
    if (!isBlank(attemptId)) {
      attempt = db.find("attempts", attemptId, user).orElse(null);
      if (attempt == null) throw ApiException.missing();
      if (isBlank(subjectId)) subjectId = attempt.path("subjectId").asText("");
      if (isBlank(knowledgeId)) knowledgeId = attempt.path("knowledgeId").asText("");
      if (isBlank(kind)) kind = attempt.path("questionKind").asText("");
    }
    ObjectNode state = findState(user, subjectId, knowledgeId, kind);
    if (attempt != null && !catalog.isLeafKnowledge(subjectId, knowledgeId)) {
      return obj("attemptId", attemptId, "pending", false, "ready", true,
          "reason", "本题缺少可靠的叶子知识点，暂无法精确推荐", "retryAfterMs", 0);
    }
    boolean pending = attempt != null && (state == null || !processed(state, attemptId));
    return obj(
        "attemptId", attemptId,
        "pending", pending,
        "ready", !pending,
        "level", state == null ? 1 : state.path("level").asInt(1),
        "targetDifficulty", state == null ? "easy" : state.path("targetDifficulty").asText("easy"),
        "reason", pending ? "正在更新推荐" : state == null ? "入门练习" : state.path("reason").asText("入门练习"),
        "updatedAt", state == null ? null : state.path("updatedAt").asText(null),
        "stateVersion", state == null ? 0 : state.path("version").asInt(0),
        "retryAfterMs", pending ? 800 : 0);
  }

  /** op146：记录推荐曝光/点击，带 recommendationId 与 attemptId 以便闭环追踪。 */
  public ObjectNode track(String user, String batchId, JsonNode body) { // op146：记录推荐曝光/点击，带 recommendationId 与 attemptId 以便闭环追踪。
    ObjectNode batch = db.find("recommendation_batches", batchId, user).orElse(null);
    if (batch == null) throw ApiException.missing();
    String eventType = body.path("eventType").asText("exposure");
    if (!eventType.equals("exposure") && !eventType.equals("click") && !eventType.equals("dismiss"))
      throw new ApiException(422, "VALIDATION_FAILED", "不支持的事件类型");
    String eventId = id();
    ObjectNode event =
        obj(
            "eventId", eventId,
            "eventType", "recommendation_" + eventType,
            "userId", user,
            "itemId", body.path("itemId").asText(batch.path("items").path(0).path("versionId").asText("")),
            "itemType", "question",
            "timestamp", now(),
            "sessionId", body.path("sessionId").asText(""),
            "source", "recommendation",
            "recommendationId", batchId,
            "attemptId", batch.path("attemptId").asText(null),
            "subjectId", batch.path("subjectId").asText(""),
            "knowledgeId", batch.path("knowledgeId").asText(""),
            "kind", batch.path("kind").asText(""),
            "difficulty", batch.path("targetDifficulty").asText(""),
            "reason", batch.path("reason").asText(""));
    outbox.enqueue(user, eventType, event);
    if (db.find("behavior_events", eventId, user).isEmpty()) db.create("behavior_events", eventId, user, event);
    int version = db.version("recommendation_batches", batchId, user);
    batch.put("status", "exposure".equals(eventType) ? "EXPOSED" : "CLICKED");
    batch.put(eventType + "At", now());
    batch.put("version", version + 1);
    db.update("recommendation_batches", batchId, user, batch, version);
    return obj("eventId", eventId, "recorded", true, "recommendationId", batchId);
  }

  private void pick(
      List<ObjectNode> picked, Set<String> used, Set<String> usedStems, List<ObjectNode> candidates, String kind,
      String excludeVersion, Set<String> attempted, boolean related, int limit) { // 按题型和候选顺序选取题目，并限制数量及重复展示。
    List<ObjectNode> ordered =
        candidates.stream()
            .filter(q -> !q.path("versionId").asText("").equals(excludeVersion))
            
            .filter(q -> kind == null || kind.isBlank() || q.path("kind").asText().equals(kind))
            .filter(q -> q.path("status").asText("published").equals("published"))
            .filter(q -> !q.path("published").isBoolean() || q.path("published").asBoolean())
            .sorted(
                Comparator.comparing((ObjectNode q) -> attempted.contains(q.path("versionId").asText()))
                    .thenComparing(q -> q.path("id").asText()))
            .collect(Collectors.toList());
    for (ObjectNode q : ordered) {
      if (picked.size() >= limit) break;
      String version = q.path("versionId").asText();
      String stem = q.path("stem").asText("").trim();
      if (version.isBlank() || used.contains(version) || used.contains("q:" + q.path("id").asText())) continue;
      if (!stem.isBlank() && usedStems.contains(stem)) continue;
      ObjectNode copy = q.deepCopy();
      copy.put("_related", related);
      picked.add(copy);
      used.add(version);
      used.add("q:" + q.path("id").asText());
      if (!stem.isBlank()) usedStems.add(stem);
    }
  }

  private ObjectNode findState(String user, String subjectId, String knowledgeId, String kind) { // 按知识点和题型选择优先级最高且较新的推荐状态。
    ObjectNode best = null;
    for (ObjectNode s : db.list("recommendation_state", user)) {
      if (!isBlank(subjectId) && !s.path("subjectId").asText("").equals(subjectId)) continue;
      if (!isBlank(knowledgeId) && !s.path("knowledgeId").asText("").equals(knowledgeId)) continue;
      if (!isBlank(kind) && !s.path("kind").asText("").equals(kind)) continue;
      if (best == null || priority(s) > priority(best)
          || (priority(s) == priority(best) && s.path("updatedAt").asText("").compareTo(best.path("updatedAt").asText("")) > 0))
        best = s;
    }
    return best;
  }

  private double priority(ObjectNode state) { // 读取推荐状态的优先级，缺失时使用错误率。
    return state.path("stats").path("priority").asDouble(
        state.path("stats").path("errorRate").asDouble());
  }

  private boolean processed(ObjectNode state, String attemptId) { // 判断推荐状态是否已处理指定作答记录。
    if (state == null) return false;
    if (attemptId == null || attemptId.isBlank()) return true;
    if (attemptId.equals(state.path("lastAttemptId").asText(""))) return true;
    for (JsonNode id : state.path("processedAttemptIds")) if (attemptId.equals(id.asText())) return true;
    return false;
  }

  private Set<String> attemptedVersions(String user) { // 收集用户已经作答的题目版本。
    Set<String> result = new HashSet<>();
    for (ObjectNode a : db.list("attempts", user)) result.add(a.path("questionVersionId").asText(""));
    return result;
  }

  private List<String> adjacentLeaves(String subjectId, String knowledgeId) { // 获取当前知识点同一父节点下的其他叶子知识点。
    if (isBlank(knowledgeId)) return List.of();
    try {
      JsonNode tree = catalog.subject(subjectId);
      String parent = "";
      for (JsonNode n : tree.path("nodes"))
        if (n.path("id").asText().equals(knowledgeId)) parent = n.path("parentId").asText("");
      if (parent.isBlank()) return List.of();
      Set<String> parents = new HashSet<>();
      for (JsonNode n : tree.path("nodes"))
        if (!n.path("parentId").asText("").isBlank()) parents.add(n.path("parentId").asText());
      List<String> result = new ArrayList<>();
      for (JsonNode n : tree.path("nodes")) {
        if (!n.path("parentId").asText("").equals(parent)) continue;
        String id = n.path("id").asText("");
        if (id.isBlank() || id.equals(knowledgeId) || parents.contains(id)) continue;
        result.add(id);
      }
      return result;
    } catch (RuntimeException e) {
      return List.of();
    }
  }

  private String knowledgeName(String knowledgeId) { // 查询知识点名称。
    if (isBlank(knowledgeId)) return "";
    try {
      return catalog.knowledge(knowledgeId).path("name").asText("");
    } catch (RuntimeException e) {
      return "";
    }
  }

  private String latestSubject(String user) { // 读取用户最近一次作答所属科目。
    ObjectNode latest = null;
    for (ObjectNode a : db.list("attempts", user))
      if (latest == null || a.path("createdAt").asText("").compareTo(latest.path("createdAt").asText("")) > 0) latest = a;
    return latest == null ? "" : latest.path("subjectId").asText("");
  }

  private static boolean isBlank(String value) { // 判断字符串是否为空或仅含空白字符。
    return value == null || value.isBlank();
  }
}
