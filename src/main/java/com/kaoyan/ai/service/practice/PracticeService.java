/**
 * 文件说明：练习业务服务，组织练习题、校验作答、判定答案并保存练习和错题相关结果。
 */
package com.kaoyan.ai.service.practice;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.*;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.analytics.KnowledgeTracingService;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.math.BigDecimal;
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
  private final RecordRepository db;
  private final CatalogService catalog;
  private final AttemptMetadata metadata;
  private final KnowledgeTracingService knowledgeTracing;
  private final com.kaoyan.ai.infrastructure.ai.ModelGateway model;

  /**
   * 创建PracticeService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   * @param metadata 作答、文件或任务元数据
   * @param model 模型调用组件或模型输出约束
   * @param knowledgeTracing 知识追踪和推荐业务服务
   */
  public PracticeService(
      RecordRepository db, CatalogService catalog, AttemptMetadata metadata,
      com.kaoyan.ai.infrastructure.ai.ModelGateway model, KnowledgeTracingService knowledgeTracing) {
    this.db = db;
    this.catalog = catalog;
    this.metadata = metadata;
    this.model = model;
    this.knowledgeTracing = knowledgeTracing;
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
        ObjectNode selected = null;
        for (JsonNode x : session.path("questions"))
          if (x.path("versionId").asText().equals(c.b("questionVersionId")))
            selected = (ObjectNode) x;
        require(selected != null, "题目不属于当前练习会话");
        validateAnswer(selected, b.path("answer"));
        ObjectNode stored = catalog.questionVersion(c.b("questionVersionId"));
        double awarded;
        boolean ok;
        if (selected.path("kind").asText().equals("text")) {
          JsonNode feedback =
              model.withSchema(
                  "ScoreDimension",
                  "按参考答案评分：题目 "
                      + selected
                      + "，学生作答 "
                      + b.path("answer")
                      + "，参考答案 "
                      + stored.path("correctAnswer")
                      + "；maxScore="
                      + selected.path("maxScore").asDouble());
          awarded = feedback.path("score").asDouble();
          require(awarded <= selected.path("maxScore").asDouble(), "模型评分超过题目满分");
          ok = awarded >= selected.path("maxScore").asDouble() * 0.6;
        } else {
          ok = correct(stored.path("correctAnswer"), b.path("answer"));
          awarded = ok ? selected.path("maxScore").asDouble() : 0;
        }
        String wrongId = null;
        ObjectNode wrong = null;
        for (ObjectNode x : db.list("wrong_items", user))
          if (x.path("question").path("versionId").asText().equals(c.b("questionVersionId")))
            wrong = x;
        if (!ok || wrong != null) {
          if (wrong == null) {
            wrongId = id();
            wrong =
                obj(
                    "id",
                    wrongId,
                    "question",
                    selected,
                    "attemptCount",
                    1,
                    "lastAttemptAt",
                    now(),
                    "mastered",
                    false,
                    "knowledgeId",
                    selected.get("knowledgeId"),
                    "version",
                    1);
            db.create("wrong_items", wrongId, user, wrong);
          } else {
            wrongId = wrong.path("id").asText();
            int v = wrong.path("version").asInt();
            wrong.put("attemptCount", wrong.path("attemptCount").asInt() + 1);
            wrong.put("lastAttemptAt", now());
            wrong.put("mastered", ok);
            wrong.put("version", v + 1);
            db.update("wrong_items", wrongId, user, wrong, v);
          }
        }
        ObjectNode attempt =
            obj(
                "id",
                id(),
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
        metadata.copyQuestionMetadata(attempt, selected);
        attempt.set("durationMs", AttemptMetadata.duration(b.path("durationMs")));
        attempt.set("changed", b.get("changed"));
        attempt.put("submittedAt", submittedAt);
        assignSequence(user, session, attempt);
        db.create("attempts", attempt.path("id").asText(), user, attempt);
        yield attempt;
      }
      case "op046" ->
          page(
              db.list("wrong_items", user).stream()
                  .filter(
                      x ->
                          !q.has("subjectId")
                              || x.path("question")
                                  .path("subjectId")
                                  .asText()
                                  .equals(c.q("subjectId")))
                  .filter(
                      x ->
                          !q.has("knowledgeId")
                              || x.path("knowledgeId").asText().equals(c.q("knowledgeId")))
                  .toList(),
              q);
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
}
