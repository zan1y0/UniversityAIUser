/**
 * 文件说明：模拟考试业务服务，管理试卷、考试会话、作答与交卷评分，并检查考试状态及资源归属。
 */
package com.kaoyan.ai.service.exam.impl;

import com.kaoyan.ai.service.exam.ExamService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.manager.practice.AttemptMetadataManager;
import com.kaoyan.ai.service.practice.PartialScoringException;
import com.kaoyan.ai.service.practice.PracticeService;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 模拟考试业务服务，管理试卷、考试会话、作答与交卷评分，并检查考试状态及资源归属。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}；{@code PracticeService practice}；{@code AttemptMetadataManager metadata}；{@code com.kaoyan.ai.infrastructure.ai.ModelGateway model}。</p>
 */
@Service("examService")
public class ExamServiceImpl implements ExamService {
  private final RecordRepository db;
  private final CatalogService catalog;
  private final PracticeService practice;
  private final AttemptMetadataManager metadata;
  private final com.kaoyan.ai.infrastructure.ai.ModelGateway model;

  /**
   * 创建ExamService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   * @param practice 练习和错题服务
   * @param metadata 作答、文件或任务元数据
   * @param model 模型调用组件或模型输出约束
   */
  public ExamServiceImpl(
      RecordRepository db,
      CatalogService catalog,
      PracticeService practice,
      AttemptMetadataManager metadata,
      com.kaoyan.ai.infrastructure.ai.ModelGateway model) { // 初始化ExamService，保存依赖或初始数据。
    this.db = db;
    this.catalog = catalog;
    this.practice = practice;
    this.metadata = metadata;
    this.model = model;
  }

  /**
   * 取得当前用户拥有的考试会话，供作答、交卷及成绩流程复用。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode session(String user, String id) { // 取得当前用户拥有的考试会话，供作答、交卷及成绩流程复用。
    ObjectNode n = db.get("exam_sessions", id, user);
    n.put("serverTime", now());
    return n;
  }

  /**
   * 根据试卷版本读取公共试卷快照，保证考试内容来自固定版本。
   *
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode paper(String version) { // 根据试卷版本读取公共试卷快照，保证考试内容来自固定版本。
    return db.publicGet("papers", version);
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   * <p>业务拒绝：VERSION_CONFLICT：本题答案已更新，请恢复会话。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    String uid = c.user();
    return switch (op) {
      case "op058" -> {
        ObjectNode stored = paper(c.b("paperVersionId"));
        JsonNode paper = stored.get("paper");
        for (ObjectNode active : db.list("exam_sessions", uid))
          if (active.path("status").asText().equals("in_progress")
              && active.path("paperVersionId").asText().equals(c.b("paperVersionId"))
              && Instant.parse(active.path("deadlineAt").asText()).isAfter(Instant.now()))
            throw ApiException.state("此试卷已有进行中的模考，请恢复该会话");
        ArrayNode qs = arr();
        for (JsonNode v : stored.path("questionVersionIds"))
          qs.add(catalog.displayQuestion(catalog.questionVersion(v.asText())));
        ObjectNode s =
            obj(
                "id",
                id(),
                "paperVersionId",
                c.b("paperVersionId"),
                "status",
                "in_progress",
                "startedAt",
                now(),
                "deadlineAt",
                Instant.now().plusSeconds(paper.path("durationMinutes").asLong() * 60).toString(),
                "serverTime",
                now(),
                "questions",
                qs,
                "answers",
                arr(),
                "version",
                1);
        db.create("exam_sessions", s.path("id").asText(), uid, s);
        yield s;
      }
      case "op059" -> session(uid, c.path("id"));
      case "op060" -> {
        ObjectNode s = session(uid, c.path("id"));
        ensureOpen(s);
        ObjectNode q = null;
        for (JsonNode x : s.path("questions"))
          if (x.path("id").asText().equals(c.path("qid"))) q = (ObjectNode) x;
        if (q == null) throw ApiException.missing();
        boolean skipped = c.body().path("status").asText().equals("skipped");
        require(skipped == !c.body().hasNonNull("answer"), "跳过状态与答案不匹配");
        if (!skipped) practice.validateAnswer(q, c.body().path("answer"));
        ArrayNode answers = (ArrayNode) s.get("answers");
        ObjectNode old = null;
        for (JsonNode a : answers)
          if (a.path("questionId").asText().equals(c.path("qid"))) old = (ObjectNode) a;
        int av = old == null ? 0 : old.path("version").asInt();
        if (av != c.integer("version"))
          throw new ApiException(409, "VERSION_CONFLICT", "本题答案已更新，请恢复会话");
        ObjectNode saved =
            obj(
                "questionId",
                c.path("qid"),
                "answer",
                c.body().get("answer"),
                "version",
                av + 1,
                "savedAt",
                now());
        saved.put("status", skipped ? "skipped" : "answered");
        JsonNode duration = AttemptMetadataManager.duration(c.body().path("durationMs"));
        JsonNode previousDuration = old == null ? null : AttemptMetadataManager.duration(old.path("durationMs"));
        if (previousDuration != null && (duration == null || previousDuration.asInt() > duration.asInt()))
          duration = previousDuration;
        saved.set("durationMs", duration);
        if (old == null) answers.add(saved);
        else {
          old.removeAll();
          old.setAll(saved);
        }
        int sv = s.path("version").asInt();
        s.put("version", sv + 1);
        db.update("exam_sessions", c.path("id"), uid, s, sv);
        yield saved;
      }
      case "op062" -> db.get("exam_results", c.path("id"), uid);
      case "op148" -> attempts(uid, c);
      case "op063" -> {
        ObjectNode stored = paper(c.q("paperVersionId"));
        require(stored.path("paper").path("id").asText().equals(c.path("id")), "试卷与版本不匹配");
        var rows =
            db.scan("exam_results", "owner", "result");
        List<ObjectNode> results =
            new ArrayList<>(
                rows.stream()
                    .filter(
                        x ->
                            x.path("result")
                                    .path("paperVersionId")
                                    .asText()
                                    .equals(c.q("paperVersionId"))
                                && x.path("result")
                                    .path("scoringStatus")
                                    .asText()
                                    .equals("completed"))
                    .toList());
        results.sort(
            Comparator.comparingDouble(x -> -x.path("result").path("totalScore").asDouble()));
        Set<String> seen = new HashSet<>();
        List<JsonNode> entries = new ArrayList<>();
        Integer myRank = null;
        double previous = Double.NaN;
        int rank = 0;
        for (ObjectNode row : results) {
          String owner = row.path("owner").asText();
          if (!seen.add(owner)) continue;
          double score = row.path("result").path("totalScore").asDouble();
          if (Double.compare(previous, score) != 0) rank = entries.size() + 1;
          previous = score;
          if (owner.equals(uid)) myRank = rank;
          String sid = row.path("result").path("sessionId").asText();
          JsonNode session = db.get("exam_sessions", sid, owner);
          String date =
              session.path("submittedAt").isTextual()
                  ? session.path("submittedAt").asText()
                  : session.path("startedAt").asText();
          entries.add(
              obj(
                  "rank",
                  rank,
                  "anonymousName",
                  "同学 " + owner.substring(0, 6),
                  "score",
                  score,
                  "submittedAt",
                  date));
        }
        ObjectNode out = page(entries, c.query());
        out.put("paperVersionId", c.q("paperVersionId"));
        out.put("sampleCount", entries.size());
        out.set("myRank", MAPPER.valueToTree(myRank));
        yield out;
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 分页查询当前用户在指定试卷版本下已交卷的历史作答记录。
   *
   * @param uid 当前用户 ID
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 历史作答分页结果，含试卷信息和按交卷时间倒序排列的记录
   */
  private ObjectNode attempts(String uid, DomainContext c) { // 查询已交卷的历史作答记录。
    ObjectNode stored = paper(c.q("paperVersionId"));
    require(stored.path("paper").path("id").asText().equals(c.path("id")), "试卷与版本不匹配");
    Map<String, ObjectNode> results = new HashMap<>();
    for (ObjectNode result : db.list("exam_results", uid))
      results.put(result.path("sessionId").asText(), result);
    List<ObjectNode> rows = new ArrayList<>();
    for (ObjectNode session : db.list("exam_sessions", uid)) {
      if (!session.path("status").asText().equals("submitted")
          || !session.path("paperVersionId").asText().equals(c.q("paperVersionId"))) continue;
      ObjectNode result = results.get(session.path("id").asText());
      if (result == null) continue;
      int answered = 0;
      for (JsonNode answer : session.path("answers"))
        if (answer.hasNonNull("answer")) answered++;
      String submittedAt =
          session.path("submittedAt").isTextual()
              ? session.path("submittedAt").asText()
              : session.path("startedAt").asText();
      rows.add(
          obj(
              "sessionId",
              session.get("id"),
              "startedAt",
              session.get("startedAt"),
              "submittedAt",
              submittedAt,
              "scoringStatus",
              result.get("scoringStatus"),
              "objectiveScore",
              result.get("objectiveScore"),
              "subjectiveEstimate",
              result.get("subjectiveEstimate"),
              "totalScore",
              result.get("totalScore"),
              "maxScore",
              result.get("maxScore"),
              "answeredCount",
              answered,
              "questionCount",
              session.path("questions").size(),
              "scoredAt",
              result.get("scoredAt")));
    }
    rows.sort(
        Comparator.comparing((JsonNode row) -> Instant.parse(row.path("submittedAt").asText()))
            .reversed());
    ObjectNode out = page(rows, c.query());
    out.set("paper", stored.path("paper"));
    return out;
  }

  /**
   * 检查考试会话仍处于可作答状态且未超过截止时间。
   * <p>业务拒绝：EXAM_CLOSED：模考已提交或作答时间已结束。</p>
   *
   * @param s 待解析或摘要计算的字符串
   */
  private void ensureOpen(ObjectNode s) { // 检查考试会话仍处于可作答状态且未超过截止时间。
    if (!s.path("status").asText().equals("in_progress")
        || !Instant.parse(s.path("deadlineAt").asText()).isAfter(Instant.now()))
      throw new ApiException(409, "EXAM_CLOSED", "模考已提交或作答时间已结束");
  }

  /**
   * 按用户、会话和期望版本关闭考试，避免过期会话继续写入。
   * <p>业务拒绝：EXAM_CLOSED：模考已提交。</p>
   *
   * @param uid 当前用户 ID
   * @param sid 考试会话 ID
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   */
  public void close(String uid, String sid, int version) { // 按用户、会话和期望版本关闭考试，避免过期会话继续写入。
    ObjectNode s = session(uid, sid);
    version(s, version);
    if (!s.path("status").asText().equals("in_progress"))
      throw new ApiException(409, "EXAM_CLOSED", "模考已提交");
    s.put("status", "submitted");
    s.put("submittedAt", now());
    s.put("version", version + 1);
    db.update("exam_sessions", sid, uid, s, version);
    ObjectNode paper = paper(s.path("paperVersionId").asText());
    ObjectNode result =
        obj(
            "kind",
            "examScore",
            "sessionId",
            sid,
            "paperVersionId",
            s.get("paperVersionId"),
            "scoringStatus",
            "queued",
            "objectiveScore",
            null,
            "subjectiveEstimate",
            null,
            "totalScore",
            null,
            "maxScore",
            paper.path("paper").get("maxScore"),
            "dimensions",
            arr(),
            "weakSubjectIds",
            arr(),
            "rubricVersion",
            "objective-exact-v1",
            "modelVersion",
            null,
            "scoreSnapshotId",
            null,
            "version",
            1);
    db.create("exam_results", sid, uid, result);
  }

  /**
   * 组织考试评分并合并客观题与模型评分结果，失败时保留可用的部分成绩。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode grade(DomainContext c) { // 组织考试评分并合并客观题与模型评分结果，失败时保留可用的部分成绩。
    ObjectNode session = session(c.user(), c.path("id"));
    ObjectNode result = db.get("exam_results", c.path("id"), c.user());
    double objective = 0, subjective = 0;
    ArrayNode dimensions = arr(), weak = arr();
    ApiException failure = null;
    boolean usedModel = false;
    for (JsonNode q : session.path("questions")) {
      JsonNode answer = null;
      for (JsonNode a : session.path("answers"))
        if (a.path("questionId").asText().equals(q.path("id").asText()) && a.hasNonNull("answer"))
          answer = a.get("answer");
      double points = 0;
      boolean isCorrect = false;
      JsonNode dimension;
      if (q.path("kind").asText().equals("text")) {
        if (answer != null) {
          try {
            dimension =
                model.withSchema(
                    "ScoreDimension",
                    "按参考答案和评分标准评估本题。name=主观题，maxScore="
                        + q.path("maxScore").asDouble()
                        + "；题目："
                        + q
                        + "；学生作答："
                        + answer
                        + "；参考："
                        + catalog
                            .questionVersion(q.path("versionId").asText())
                            .path("correctAnswer"));
            require(
                dimension.path("score").asDouble() <= q.path("maxScore").asDouble()
                    && dimension.path("maxScore").asDouble() == q.path("maxScore").asDouble(),
                "模型评分超出本题范围");
            points = dimension.path("score").asDouble();
            isCorrect = points >= q.path("maxScore").asDouble() * 0.6;
            usedModel = true;
          } catch (ApiException e) {
            failure = e;
            continue;
          }
        } else
          dimension =
              obj("name", "主观题", "score", 0, "maxScore", q.get("maxScore"), "feedback", "未作答");
        subjective += points;
      } else {
        isCorrect = answer != null && practice.correct(
            catalog.questionVersion(q.path("versionId").asText()).get("correctAnswer"), answer);
        points = isCorrect ? q.path("maxScore").asDouble() : 0;
        objective += points;
        dimension =
            obj(
                "name",
                "客观题 " + (dimensions.size() + 1),
                "score",
                points,
                "maxScore",
                q.get("maxScore"),
                "feedback",
                answer == null ? "未作答" : isCorrect ? "作答正确" : "复习对应知识点");
      }
      ObjectNode item = (ObjectNode) dimension;
      item.set("questionId", q.get("id"));
      item.set("questionVersionId", q.get("versionId"));
      item.set("correct", answer == null ? null : MAPPER.valueToTree(isCorrect));
      dimensions.add(item);
      if (points < q.path("maxScore").asDouble()
          && !weak.toString().contains(q.path("subjectId").asText())) weak.add(q.get("subjectId"));
    }
    result.put("objectiveScore", objective);
    result.set("dimensions", dimensions);
    result.set("weakSubjectIds", weak);
    result.set("modelVersion", MAPPER.valueToTree(usedModel ? model.version() : null));
    if (failure != null) {
      result.put("scoringStatus", "failed_retryable");
      result.putNull("subjectiveEstimate");
      result.putNull("totalScore");
      throw new PartialScoringException(result, failure);
    }
    result.put("subjectiveEstimate", subjective);
    result.put("totalScore", objective + subjective);
    result.put("scoringStatus", "completed");
    result.put("scoreSnapshotId", id());
    return result;
  }

  /**
   * 保存考试评分结果及关联状态，供后续成绩查询使用。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param sessionId 登记订阅时的会话 ID
   * @param result 当前步骤返回的业务或模型结果
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode saveResult(String user, String sessionId, ObjectNode result) { // 保存考试评分结果及关联状态，供后续成绩查询使用。
    ObjectNode old = db.get("exam_results", sessionId, user);
    if (old.path("scoringStatus").asText().equals("completed")) return old;
    int version = old.path("version").asInt();
    result.put("version", version + 1);
    if (result.path("scoringStatus").asText().equals("completed"))
      result.put("scoredAt", now());
    db.update("exam_results", sessionId, user, result, version);
    if (result.path("scoringStatus").asText().equals("completed")) {
      saveGradedAnswers(user, sessionId, result);
      String snapshot = result.path("scoreSnapshotId").asText();
      db.create(
          "score_snapshots",
          snapshot,
          user,
          obj(
              "id",
              snapshot,
              "sessionId",
              sessionId,
              "score",
              result.get("totalScore"),
              "maxScore",
              result.get("maxScore"),
              "createdAt",
              now()));
    }
    return result;
  }

  /**
   * 将逐题评分信息与作答记录关联保存，供解析和学习证据追溯。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param sessionId 登记订阅时的会话 ID
   * @param result 当前步骤返回的业务或模型结果
   */
  private void saveGradedAnswers(String user, String sessionId, ObjectNode result) { // 将逐题评分信息与作答记录关联保存，供解析和学习证据追溯。
    ObjectNode session = db.get("exam_sessions", sessionId, user);
    Map<String, JsonNode> saved = new HashMap<>(), grades = new HashMap<>();
    for (JsonNode a : session.path("answers")) saved.put(a.path("questionId").asText(), a);
    for (JsonNode grade : result.path("dimensions"))
      grades.put(grade.path("questionVersionId").asText(), grade);
    ArrayNode answers = arr();
    for (JsonNode question : session.path("questions")) {
      String questionId = question.path("id").asText();
      JsonNode grade = grades.get(question.path("versionId").asText());
      ObjectNode answer = saved.get(questionId) instanceof ObjectNode existing ? existing
          : obj("questionId", questionId, "answer", null, "version", 1, "savedAt", null);
      answer.put("status", answer.hasNonNull("answer") ? "answered"
          : "skipped".equals(answer.path("status").asText()) ? "skipped" : "unanswered");
      answer.set("questionVersionId", question.get("versionId"));
      metadata.copyQuestionMetadata(answer, question);
      answer.set("correct", grade.get("correct"));
      answer.set("score", grade.get("score"));
      answer.set("maxScore", grade.get("maxScore"));
      answers.add(answer);
    }
    session.set("answers", answers);
    int version = session.path("version").asInt();
    session.put("version", version + 1);
    db.update("exam_sessions", sessionId, user, session, version);
  }

  /**
   * 依据试题及评分输入计算或组织估分结果。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode estimate(DomainContext c) { // 依据试题及评分输入计算或组织估分结果。
    double sum = 0;
    Double scale = null;
    List<Double> scores = new ArrayList<>();
    for (JsonNode id : c.body().path("scoreSnapshotIds")) {
      ObjectNode s = db.get("score_snapshots", id.asText(), c.user());
      double value = s.path("score").asDouble();
      if (scale == null) scale = s.path("maxScore").asDouble();
      else require(scale == s.path("maxScore").asDouble(), "估分快照必须使用相同满分量尺");
      scores.add(value);
      sum += value;
    }
    double mean = sum / scores.size();
    double variance = 0;
    for (double score : scores) variance += Math.pow(score - mean, 2);
    double spread = scores.size() > 1 ? Math.sqrt(variance / (scores.size() - 1)) : 0;
    return obj(
        "kind",
        "scoreEstimate",
        "estimatedScore",
        mean,
        "lowerBound",
        Math.max(0, mean - spread),
        "upperBound",
        Math.min(500, mean + spread),
        "strategy",
        arr("估分仅基于提交的同量尺成绩快照；样本少时不能解释为统计置信区间。", "优先复习模考错题及薄弱知识点。"),
        "scoreSnapshotIds",
        c.body().get("scoreSnapshotIds"),
        "methodVersion",
        "snapshot-mean-stddev-v1",
        "sources",
        arr(),
        "modelVersion",
        "rule-estimator-v1");
  }
}
