/**
 * 文件说明：训练序列服务，按用户和科目整理历史作答及题目元数据，生成知识追踪输入或导出响应。
 */
package com.kaoyan.ai.service.analytics.impl;

import com.kaoyan.ai.service.analytics.TrainingSequenceService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.manager.practice.AttemptMetadataManager;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 训练序列服务，按用户和科目整理历史作答及题目元数据，生成知识追踪输入或导出响应。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code AttemptMetadataManager metadata}。</p>
 */
@Service("trainingSequenceService")
public class TrainingSequenceServiceImpl implements TrainingSequenceService {
  private final RecordRepository db;
  private final AttemptMetadataManager metadata;

  /**
   * 创建TrainingSequenceService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param metadata 作答、文件或任务元数据
   */
  public TrainingSequenceServiceImpl(RecordRepository db, AttemptMetadataManager metadata) { // 初始化TrainingSequenceService，保存依赖或初始数据。
    this.db = db;
    this.metadata = metadata;
  }

  /**
   * 按请求的科目、时间等条件导出当前用户训练序列，供模型或联调使用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode export(DomainContext c) { // 按请求的科目、时间等条件导出当前用户训练序列，供模型或联调使用。
    Instant now = Instant.now();
    Instant cutoff = c.query().hasNonNull("asOf") ? instant(c.q("asOf")) : now;
    require(cutoff != null && !cutoff.isAfter(now), "导出截止时间必须是有效的历史 UTC 时间");
    ObjectNode page = page(sequence(c.user(), c.q("subjectId"), cutoff), c.query());
    page.put("asOf", cutoff.toString());
    page.put("schemaVersion", "training-sequence-v1");
    return page;
  }

  /**
   * 按用户、科目及截止时间汇集有效历史作答，生成有序训练证据列表。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param cutoff 查询或有效性判断的时间截点
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> sequence(String user, String subject, Instant cutoff) { // 按用户、科目及截止时间汇集有效历史作答，生成有序训练证据列表。
    List<ObjectNode> rows = new ArrayList<>();
    var snapshots = metadata.snapshots(user);
    String studentKey = db.fingerprint(obj("trainingStudent", user));
    Map<String, Integer> legacySequences = new HashMap<>();
    Map<List<String>, Integer> legacyAttempts = new HashMap<>();
    List<ObjectNode> attempts = new ArrayList<>(db.list("attempts", user));
    attempts.sort(Comparator.comparing((ObjectNode a) -> instant(a.path("createdAt").asText()),
        Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(a -> a.path("id").asText()));
    for (ObjectNode attempt : attempts) {
      Instant scoredAt = instant(attempt.path("createdAt").asText());
      if (scoredAt == null || scoredAt.isAfter(cutoff)) continue;
      String session = attempt.path("sessionId").asText();
      String questionVersion = attempt.path("questionVersionId").asText();
      JsonNode snapshot = snapshots.resolve(attempt);
      int seq = legacySequences.merge(session, 1, Integer::sum);
      int attemptNo = legacyAttempts.merge(List.of(session, questionVersion), 1, Integer::sum);
      if (!matchesSubject(snapshot, subject)) continue;
      Instant submittedAt = instant(attempt.path("submittedAt").asText());
      ObjectNode row = row(attempt, snapshot, studentKey, "practice", session, questionVersion,
          attempt.path("id").asText(), attempt.path("seq").asInt(seq),
          submittedAt == null ? scoredAt : submittedAt, scoredAt, "answered");
      row.put("attemptNo", attempt.path("attemptNo").asInt(attemptNo));
      row.set("changed", attempt.get("changed"));
      rows.add(row);
    }
    Map<String, ObjectNode> results = new HashMap<>();
    for (ObjectNode result : db.list("exam_results", user))
      if ("completed".equals(result.path("scoringStatus").asText()))
        results.put(result.path("sessionId").asText(), result);
    for (ObjectNode session : db.list("exam_sessions", user)) {
      if (!"submitted".equals(session.path("status").asText())) continue;
      String sessionId = session.path("id").asText();
      JsonNode result = results.get(sessionId);
      if (result == null) continue;
      Instant scoredAt = instant(result.path("scoredAt").asText());
      Instant submittedAt = instant(session.path("submittedAt").asText());
      if (scoredAt == null || scoredAt.isAfter(cutoff) || submittedAt == null) continue;
      int seq = 0;
      for (JsonNode answer : session.path("answers")) {
        seq++;
        if (!answer.hasNonNull("questionVersionId") || !matchesSubject(answer, subject)) continue;
        String questionVersion = answer.path("questionVersionId").asText();
        Instant savedAt = instant(answer.path("savedAt").asText());
        rows.add(row(answer, answer, studentKey, "exam", sessionId, questionVersion,
            sessionId + "/" + questionVersion, seq, savedAt == null ? submittedAt : savedAt,
            scoredAt, answer.path("status").asText()));
      }
    }
    rows.sort(Comparator.comparing((ObjectNode a) -> instant(a.path("createdAt").asText()))
        .thenComparing(a -> a.path("sessionId").asText())
        .thenComparingInt(a -> a.path("seq").asInt())
        .thenComparing(a -> a.path("eventId").asText()));
    return rows;
  }

  /**
   * 将单条作答及题目快照转换为规范化训练行。
   *
   * @param attempt 用户作答记录
   * @param snapshot 用于保持历史口径的题目或业务快照
   * @param studentKey 请求中定位目标学生的字段名
   * @param source 请求来源、数据来源或推理来源标识
   * @param session 当前兼容 HTTP 会话
   * @param question 题目数据或评分快照
   * @param eventId 数据库事件序号
   * @param seq 训练或事件的顺序号
   * @param submittedAt 作业提交时间
   * @param scoredAt 作答评分完成时间
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode row(JsonNode attempt, JsonNode snapshot, String studentKey, String source,
      String session, String question, String eventId, int seq, Instant submittedAt,
      Instant scoredAt, String status) { // 将单条作答及题目快照转换为规范化训练行。
    ArrayNode flags = arr();
    JsonNode duration = AttemptMetadataManager.duration(attempt.path("durationMs"));
    if (duration == null && attempt.hasNonNull("durationMs")) flags.add("invalid_duration");
    if (!snapshot.hasNonNull("knowledgeId") || !snapshot.hasNonNull("subjectId"))
      flags.add("missing_question_metadata");
    boolean answered = status.equals("answered");
    boolean hasAnswer = AttemptMetadataManager.hasAnswer(attempt.path("answer"));
    if (answered && !hasAnswer) flags.add("empty_answer");
    double score = attempt.path("score").asDouble(Double.NaN);
    double maxScore = attempt.path("maxScore").asDouble(Double.NaN);
    boolean validScore = attempt.path("score").isNumber() && attempt.path("maxScore").isNumber()
        && Double.isFinite(score) && Double.isFinite(maxScore)
        && maxScore >= 0 && score >= 0 && score <= maxScore;
    if (!validScore) flags.add("invalid_score");
    boolean usable = answered && hasAnswer && validScore && snapshot.hasNonNull("knowledgeId")
        && snapshot.hasNonNull("subjectId") && attempt.path("correct").isBoolean();
    ObjectNode row = obj("userId", studentKey, "eventId", eventId, "source", source,
        "sessionId", session, "seq", seq, "questionVersionId", question, "status", status,
        "correct", usable ? attempt.get("correct") : null, "score", validScore ? score : null,
        "maxScore", validScore ? maxScore : null,
        "scoreRatio", usable && maxScore > 0 ? score / maxScore : null,
        "createdAt", submittedAt.toString(), "scoredAt", scoredAt.toString(),
        "durationMs", duration, "qualityFlags", flags);
    metadata.copyQuestionMetadata(row, snapshot);
    return row;
  }

  /**
   * 检查作答或题目是否属于所请求的科目。
   *
   * @param snapshot 用于保持历史口径的题目或业务快照
   * @param subject 学习科目标识
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean matchesSubject(JsonNode snapshot, String subject) { // 检查作答或题目是否属于所请求的科目。
    return subject.isEmpty() || subject.equals(snapshot.path("subjectId").asText());
  }

  /**
   * 解析训练记录时间，供有效时间筛选及排序使用。
   *
   * @param value 待校验、转换或保存的值
   * @return 处理得到的 {@code Instant} 对象，供调用链后续步骤使用
   */
  private static Instant instant(String value) { // 解析训练记录时间，供有效时间筛选及排序使用。
    try {
      return Instant.parse(value);
    } catch (DateTimeParseException e) {
      return null;
    }
  }
}
