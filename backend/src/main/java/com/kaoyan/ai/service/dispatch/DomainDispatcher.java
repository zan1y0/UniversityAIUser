/**
 * 文件说明：领域操作分派器，将契约操作交给对应服务，协调异步模型任务及结果持久化和完成流程。
 */
package com.kaoyan.ai.service.dispatch;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.ai.ModelGateway;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.analytics.AnalyticsService;
import com.kaoyan.ai.service.analytics.KnowledgeTracingService;
import com.kaoyan.ai.service.profile.AvatarService;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.exam.ExamService;
import com.kaoyan.ai.service.interview.InterviewService;
import com.kaoyan.ai.service.interview.InterviewSummaries;
import com.kaoyan.ai.service.job.JobService;
import com.kaoyan.ai.service.news.NewsService;
import com.kaoyan.ai.service.plan.PlanService;
import com.kaoyan.ai.service.practice.PracticeService;
import com.kaoyan.ai.service.practice.RecommendationService;
import com.kaoyan.ai.service.profile.ProfileService;
import com.kaoyan.ai.service.qa.QaService;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 领域操作分派器，将契约操作交给对应服务，协调异步模型任务及结果持久化和完成流程。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code ProfileService profiles}；{@code CatalogService catalog}；{@code AvatarService avatar}；{@code PracticeService practice}；{@code PlanService plans}；{@code ExamService exams}；{@code QaService qa}；{@code AnalyticsService analytics}；{@code KnowledgeTracingService knowledgeTracing}；{@code NewsService news}。</p>
 */
//业务请求的分发器：根据操作编号，把请求交给对应的业务服务处理
@Service
public class DomainDispatcher {
  // 【答辩】消息队列/异步任务入口：ASYNC 里的 op 会进入 enqueue()，写任务表并投递 MQ；其余 op 同步执行。
  private static final Set<String> ASYNC =
      Set.of(
          "op014", "op023", "op026", "op028", "op029", "op030", "op033", "op035", "op036", "op038",
          "op039", "op050", "op054", "op061", "op064", "op066", "op067", "op069");
  private final ProfileService profiles;
  private final CatalogService catalog;
  private final AvatarService avatar;
  private final PracticeService practice;
  private final RecommendationService recommendations;
  private final PlanService plans;
  private final ExamService exams;
  private final QaService qa;
  private final AnalyticsService analytics;
  private final KnowledgeTracingService knowledgeTracing;
  private final NewsService news;
  private final InterviewService interviews;
  private final RecordRepository db;
  private final JobService jobs;
  private final FileService files;
  private final ModelGateway model;

  /**
   * 创建DomainDispatcher实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param profiles 用户学习资料服务
   * @param catalog 公共目录查询服务
   * @param avatar 虚拟导学助手服务
   * @param practice 练习和错题服务
   * @param plans 学习计划服务
   * @param exams 模拟考试服务
   * @param qa 智能答疑服务
   * @param analytics 学习统计服务
   * @param knowledgeTracing 知识追踪和推荐业务服务
   * @param news 政策及通知服务
   * @param interviews 复试面试服务
   * @param db 业务持久化访问组件
   * @param jobs 后台任务服务
   * @param files 文件存储与内容校验服务
   * @param model 模型调用组件或模型输出约束
   */
  public DomainDispatcher(
      ProfileService profiles,
      CatalogService catalog,
      AvatarService avatar,
      PracticeService practice,
      RecommendationService recommendations,
      PlanService plans,
      ExamService exams,
      QaService qa,
      AnalyticsService analytics,
      KnowledgeTracingService knowledgeTracing,
      NewsService news,
      InterviewService interviews,
      RecordRepository db,
      JobService jobs,
      FileService files,
      ModelGateway model) { // 初始化DomainDispatcher，保存依赖或初始数据。
    this.profiles = profiles;
    this.catalog = catalog;
    this.avatar = avatar;
    this.practice = practice;
    this.recommendations = recommendations;
    this.plans = plans;
    this.exams = exams;
    this.qa = qa;
    this.analytics = analytics;
    this.knowledgeTracing = knowledgeTracing;
    this.news = news;
    this.interviews = interviews;
    this.db = db;
    this.jobs = jobs;
    this.files = files;
    this.model = model;
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    if (op.equals("schoolOptions")) return catalog.execute(op, c);
    if (op.equals("op149")) return catalog.execute(op, c);
    if (ASYNC.contains(op)) {
      if (rejectUnconfiguredModelJobs && Set.of("op014", "op026", "op028", "op029", "op030",
          "op033", "op035", "op038", "op039", "op066", "op067", "op069").contains(op)) model.ready();
      return enqueue(op, c);
    }
    int n = Integer.parseInt(op.substring(2));
    if (n == 4) return profiles.get(c.user());
    if (n == 5) return profiles.update(c);
    if (n == 8) {
      files.delete(c.path("id"), c.user());
      return null;
    }
    if (n == 9) return jobs.get(c.user(), c.path("id"));
    if (n >= 11 && n <= 18) return avatar.execute(op, c);
    if (n >= 19 && n <= 36 || n == 57 || n == 70) {
      JsonNode out = catalog.execute(op, c);
      return n == 25 ? catalog.publicTree((ObjectNode) out) : out;
    }
    if (n >= 37 && n <= 42) return qa.execute(op, c);
    if (n >= 43 && n <= 49 || n == 142 || n == 143) return practice.execute(op, c);
    if (n >= 144 && n <= 147) {
      return switch (op) {
        case "op144" -> recommendations.recommendations(
            c.user(), c.q("subjectId"), c.q("knowledgeId"), c.q("kind"), c.q("attemptId"), c.query().path("limit").asInt());
        case "op145" -> recommendations.status(
            c.user(), c.q("subjectId"), c.q("knowledgeId"), c.q("kind"), c.q("attemptId"));
        case "op146" -> recommendations.track(c.user(), c.path("id"), c.body());
        case "op147" -> recommendations.start(c.user(), c.path("id"));
        default -> throw new IllegalArgumentException(op);
      };
    }
    if (n >= 51 && n <= 56) return plans.execute(op, c);
    if (n >= 58 && n <= 64 || n == 148) return exams.execute(op, c);
    if (n >= 65 && n <= 69) return interviews.execute(op, c);
    if (n >= 71 && n <= 74) return analytics.execute(op, c);
    if (n >= 139 && n <= 141) return knowledgeTracing.execute(op, c);
    if (n >= 75 && n <= 81) return news.execute(op, c);
    throw new IllegalArgumentException(op);
  }

  @org.springframework.beans.factory.annotation.Value("${app.reject-unconfigured-model-jobs:false}")
  private boolean rejectUnconfiguredModelJobs;

  /**
   * 按操作及资源创建后台模型任务，把需要异步执行的输入交给任务服务持久化。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode enqueue(String op, DomainContext c) { // 按操作及资源创建后台模型任务，把需要异步执行的输入交给任务服务持久化。
    String kind, resource = null;
    switch (op) {
      case "op014" -> {
        kind = "avatarInteraction";
        if (c.body().has("fileId")) files.metadata(c.b("fileId"), c.user(), "avatarAudio");
      }
      case "op023" -> {
        kind = "schoolEvaluation";
        catalog.program(c.b("programId"));
        version(profiles.get(c.user()), c.integer("profileVersion"));
      }
      case "op026" -> {
        kind = "explanation";
        catalog.knowledge(c.b("knowledgeId"));
        require(c.integer("version") == 1, "知识库版本不匹配");
      }
      case "op028", "op029", "op030" -> kind = "studyFeedback";
      case "op033" -> {
        kind = "explanation";
        ObjectNode book = db.publicGet("books", c.b("bookId"));
        require(book.path("edition").asText().equals(c.b("edition")), "参考书版本不匹配");
        boolean found = false;
        for (JsonNode x : book.path("chapters"))
          if (x.path("id").asText().equals(c.b("chapterId"))) found = true;
        require(found, "章节不属于当前参考书");
      }
      case "op035" -> {
        kind = "explanation";
        catalog.questionVersion(c.b("questionVersionId"));
      }
      case "op036" -> {
        kind = "prediction";
        catalog.subject(c.b("subjectId"));
        require(
            c.body().path("historyRange").path("fromYear").asInt()
                <= c.body().path("historyRange").path("toYear").asInt(),
            "历史年份范围错误");
      }
      case "op038" -> {
        kind = "recognition";
        files.metadata(c.b("fileId"), c.user(), "qaImage");
        // 拍照搜题不要求先选学科：未填学科时不再校验目录科目，识别结果用全零 UUID 占位。
        if (c.body().hasNonNull("subjectId")) catalog.subject(c.b("subjectId"));
      }
      case "op039" -> {
        kind = "qa";
        ObjectNode message = qa.prepareMessage(c);
        resource = message.path("id").asText();
        ObjectNode accepted = jobs.enqueue(op, kind, c, resource);
        accepted.remove("resourceId");
        accepted.put("messageId", resource);
        accepted.put("contextVersion", message.path("contextVersion").asInt());
        return accepted;
      }
      case "op050" -> {
        kind = "plan";
        version(profiles.get(c.user()), c.integer("profileVersion"));
        require(LocalDate.parse(c.b("targetDate")).isAfter(today()), "目标日期必须晚于今天");
      }
      case "op054" -> {
        kind = "plan";
        ObjectNode p = plans.get(c.user(), c.path("id"));
        version(p, c.integer("progressVersion"));
        require(p.path("status").asText().equals("active"), "仅生效计划可调整");
      }
      case "op061" -> {
        kind = "examScore";
        resource = c.path("id");
        exams.close(c.user(), resource, c.integer("version"));
        ObjectNode accepted = jobs.enqueue(op, kind, c, resource);
        ObjectNode submission =
            obj(
                "submissionId",
                id(),
                "sessionId",
                resource,
                "jobId",
                accepted.get("jobId"),
                "status",
                "queued",
                "scoringStatus",
                "queued",
                "submittedAt",
                now(),
                "serverTime",
                now(),
                "resultUrl",
                "/api/v1/mock-exams/sessions/" + resource + "/result");
        db.create("exam_submissions", resource, c.user(), submission);
        return submission;
      }
      case "op064" -> {
        kind = "scoreEstimate";
        version(profiles.get(c.user()), c.integer("profileVersion"));
        for (JsonNode s : c.body().path("scoreSnapshotIds"))
          db.get("score_snapshots", s.asText(), c.user());
      }
      case "op066" -> {
        kind = "interviewTurn";
        resource = c.path("id");
        interviews.ensureRunning(c);
        if (c.body().has("audioFileId"))
          files.metadata(c.b("audioFileId"), c.user(), "interviewAudio");
      }
      case "op067" -> {
        kind = "interviewReport";
        resource = c.path("id");
        interviews.finish(c);
      }
      case "op069" -> {
        kind = "introductionReview";
        catalog.program(c.b("programId"));
      }
      default -> throw new IllegalArgumentException(op);
    }
    return jobs.enqueue(op, kind, c, resource);
  }

  /**
   * 检查当前操作是否属于模型参与的异步操作集合，供执行流程分流。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean requiresModel(String op) { // 检查当前操作是否属于模型参与的异步操作集合，供执行流程分流。
    return Set.of(
            "op014", "op026", "op028", "op029", "op030", "op033", "op035", "op038", "op039",
            "op061", "op066", "op067", "op069")
        .contains(op);
  }

  /**
   * 根据操作类型将模型结果写回对应业务资源，并关联任务、版本及后续事件。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @param result 当前步骤返回的业务或模型结果
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode persistModelResult(String op, DomainContext c, JsonNode result) { // 根据操作类型将模型结果写回对应业务资源，并关联任务、版本及后续事件。
    if (op.equals("op061")) return exams.saveResult(c.user(), c.path("id"), (ObjectNode) result);
    if (op.equals("op038")) db.create("recognitions", result.path("id").asText(), c.user(), result);
    if (op.equals("op039")) {
      ObjectNode m = (ObjectNode) result.path("message");
      ObjectNode current = db.get("qa_messages", m.path("id").asText(), c.user());
      if (current.path("status").asText().equals("cancelled")) throw ApiException.state("消息已取消");
      int v = current.path("version").asInt();
      m.put("version", v + 1);
      db.update("qa_messages", m.path("id").asText(), c.user(), m, v);
    }
    if (op.equals("op066")) {
      db.create("interview_turns", result.path("id").asText(), c.user(), result);
      ObjectNode i = db.get("interviews", c.path("id"), c.user());
      int v = i.path("version").asInt();
      i.put("version", v + 1);
      db.update("interviews", c.path("id"), c.user(), i, v);
    }
    if (op.equals("op067")) {
      ObjectNode old = db.get("interview_reports", c.path("id"), c.user());
      int v = old.path("version").asInt();
      ((ObjectNode) result).put("version", v + 1);
      db.update("interview_reports", c.path("id"), c.user(), (ObjectNode) result, v);
    }
    return result;
  }

  /**
   * 根据异步操作标识执行计划生成、考试评分或其他任务完成分支，把结果保存到对应用户资源并返回完成数据。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @param job 持久化后台任务记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode complete(String op, DomainContext c, JsonNode job) { // 根据异步操作标识执行计划生成、考试评分或其他任务完成分支，把结果保存到对应用户资源并返回完成数据。
    return switch (op) {
      case "op050" -> plans.generate(c, null);
      case "op054" -> plans.adjustment(c);
      case "op061" -> exams.grade(c);
      case "op064" -> exams.estimate(c);
      case "op023" -> {
        ObjectNode p = catalog.program(c.b("programId"));
        String eid = id();
        ObjectNode evaluation =
            obj(
                "kind",
                "schoolEvaluation",
                "id",
                eid,
                "programId",
                c.b("programId"),
                "status",
                "insufficient_data",
                "probability",
                null,
                "reason",
                "缺少经过校准的历史录取样本，不能计算可靠上岸概率。",
                "missingFields",
                arr("calibratedHistoricalAdmissions"),
                "risks",
                arr("估计分数不能作为录取承诺"),
                "sources",
                p.get("sources"),
                "modelVersion",
                "data-availability-rule-v1",
                "calibrationVersion",
                null,
                "snapshotId",
                p.get("snapshotId"),
                "createdAt",
                now());
        db.create("evaluations", eid, c.user(), evaluation);
        yield evaluation;
      }
      case "op026", "op033", "op035" -> {
        String context =
            op.equals("op026")
                ? catalog.knowledge(c.b("knowledgeId")).toString()
                : op.equals("op035")
                    ? catalog.questionVersion(c.b("questionVersionId")).path("question").toString()
                    : db.publicGet("books", c.b("bookId")).toString();
        JsonNode explanation =
            model.withSchema(
                "Explanation",
                "请按学习程度精讲，并仅给解题思路。输入：" + c.body() + "；课程资料：" + context);
        if (op.equals("op026")) generatePointNotes(c.b("knowledgeId"), context);
        if (op.equals("op035")) {
          String eventId = id();
          db.create("behavior_events", eventId, c.user(), obj("eventId", eventId,
              "name", "explanation_view", "eventType", "explanation_view", "source", "server_explanation",
              "itemId", c.b("questionVersionId"), "timestamp", now(), "receivedAt", now()));
        }
        yield explanation;
      }
      case "op028", "op029", "op030" ->
          model.withSchema(
              "StudyFeedback", "公共课练习反馈；taskType 应为 " + c.b("type") + "。输入：" + c.body());
      case "op036" -> {
        JsonNode range = c.body().path("historyRange");
        int from = range.path("fromYear").asInt(), to = range.path("toYear").asInt();
        Map<String, Integer> counts = new HashMap<>();
        int total = 0;
        for (ObjectNode x : catalog.records("questions")) {
          int year = x.path("year").asInt();
          if (year >= from
              && year <= to
              && x.path("question").path("subjectId").asText().equals(c.b("subjectId"))) {
            total++;
            counts.merge(x.path("question").path("knowledgeId").asText(), 1, Integer::sum);
          }
        }
        ArrayNode points = arr();
        for (var e : counts.entrySet())
          points.add(
              obj(
                  "knowledgeId",
                  e.getKey(),
                  "reason",
                  "在当前题库历史范围出现 " + e.getValue() + " 次；仅供复习优先级参考。",
                  "frequency",
                  (double) e.getValue() / total,
                  "confidence",
                  0));
        yield obj(
            "kind",
            "prediction",
            "subjectId",
            c.b("subjectId"),
            "targetYear",
            c.integer("targetYear"),
            "points",
            points,
            "disclaimer",
            "题库频率不代表命题概率；未校准置信度置零，不保证押题命中。",
            "sources",
            arr(),
            "modelVersion",
            "historical-frequency-v1");
      }
      case "op038" -> {
        ObjectNode file = files.metadata(c.b("fileId"), c.user(), "qaImage");
        String rid = id();
        // 拍照搜题不要求先选学科：缺省时用全零 UUID 占位，与答疑会话的处理保持一致。
        String recognitionSubject =
            c.body().hasNonNull("subjectId")
                ? c.b("subjectId")
                : "00000000-0000-0000-0000-000000000000";
        JsonNode result =
            model.recognize(
                "Recognition",
                "仅识别文字，不解题；id="
                    + rid
                    + "，fileId="
                    + c.b("fileId")
                    + "，subjectId="
                    + recognitionSubject
                    + "，requiresConfirmation=true，createdAt="
                    + now(),
                file.path("mimeType").asText(),
                files.bytes(c.b("fileId"), c.user(), "qaImage"));
        ObjectNode n = (ObjectNode) result;
        n.put("id", rid);
        n.put("fileId", c.b("fileId"));
        n.put("subjectId", recognitionSubject);
        n.put("requiresConfirmation", true);
        n.put("createdAt", now());
        yield n;
      }
      case "op039" -> {
        ObjectNode m = db.get("qa_messages", job.path("resourceId").asText(), c.user());
        JsonNode guidance =
            model.withSchema(
                "QaGuidance", "多轮学习问题：" + qa.context(c) + "。只能给步骤、提示、方法，绝不能给最终答案。避免使用答案结论字段。");
        m.set("guidance", guidance);
        m.put("status", "completed");
        yield obj("kind", "qa", "message", m);
      }
      case "op014" -> {
        String contextId = c.b("contextId");
        String text = c.b("text");
        String transcript = null;
        if (c.body().has("fileId")) {
          ObjectNode f = files.metadata(c.b("fileId"), c.user(), "avatarAudio");
          text =
              model.transcribe(
                  files.bytes(c.b("fileId"), c.user(), "avatarAudio"),
                  f.path("mimeType").asText(),
                  "audio.wav");
          transcript = text;
        }
        StringBuilder history = new StringBuilder();
        int turns = 0;
        for (ObjectNode t : db.list("avatar_interactions", c.user())) {
          if (!t.path("contextId").asText().equals(contextId)) continue;
          if (turns++ >= 6) break;
          history
              .append("用户：")
              .append(abbreviate(t.path("text").asText(), 200))
              .append("；助手：")
              .append(abbreviate(t.path("reply").asText(), 200))
              .append("；");
        }
        JsonNode response =
            model.withSchema(
                "AvatarInteraction",
                "数字人陪伴督学，参考用户模式："
                    + avatar.execute("op012", c)
                    + "；同一会话历史："
                    + (history.isEmpty() ? "无" : history)
                    + "；用户说："
                    + text
                    + "；audioFileId 返回 null；不要虚构生成音频。");
        ObjectNode result = (ObjectNode) response;
        result.set("transcript", MAPPER.valueToTree(transcript));
        result.putNull("audioFileId");
        db.create(
            "avatar_interactions",
            id(),
            c.user(),
            obj(
                "contextId",
                contextId,
                "text",
                text,
                "reply",
                result.path("text").asText(),
                "createdAt",
                now()));
        yield result;
      }
      case "op066" -> {
        ObjectNode interview = db.get("interviews", c.path("id"), c.user());
        String text = c.b("text");
        if (c.body().has("audioFileId")) {
          ObjectNode f = files.metadata(c.b("audioFileId"), c.user(), "interviewAudio");
          text =
              model.transcribe(
                  files.bytes(c.b("audioFileId"), c.user(), "interviewAudio"),
                  f.path("mimeType").asText(),
                  "audio.wav");
        }
        String tid = id();
        ObjectNode result =
            (ObjectNode)
                model.withSchemaQuick(
                    "InterviewTurn",
                    "模拟复试；id="
                        + tid
                        + "，interviewId="
                        + c.path("id")
                        + "，transcript="
                        + text
                        + "。根据表现提供评分和追问，不能臆测真实招生安排。会话："
                        + interview);
        result.put("id", tid);
        result.put("interviewId", c.path("id"));
        result.put("transcript", text);
        yield result;
      }
      case "op067" -> {
        var turns =
            db.list("interview_turns", c.user()).stream()
                .filter(x -> x.path("interviewId").asText().equals(c.path("id")))
                .toList();
        if (turns.isEmpty())
          throw new ApiException(503, "DEPENDENCY_UNAVAILABLE", "评分服务暂不可用，请稍后重试");
        ObjectNode result =
            (ObjectNode)
                model.withSchemaQuick(
                    "InterviewReport",
                    "仅基于完成的复试对话评分；interviewId="
                        + c.path("id")
                        + "，status=completed，version=2，rubricVersion=interview-v1；"
                        + "summary 必须是 2 到 3 句中文总评，依次概括整体表现、相对优势和主要改进方向，"
                        + "不能省略，不能为 null 或空字符串；"
                        + "dimensions 汇总各轮考察维度并按维度名称合并，保留 name、score、maxScore、feedback；turns="
                        + turns);
        if (result.path("summary").isNull() || result.path("summary").asText("").isBlank()) {
          result.put("summary", InterviewSummaries.derive(result.path("dimensions")));
        }
        result.put("interviewId", c.path("id"));
        result.set("turns", MAPPER.valueToTree(turns));
        ObjectNode old = db.get("interview_reports", c.path("id"), c.user());
        result.put("version", old.path("version").asInt() + 1);
        yield result;
      }
      case "op069" ->
          model.withSchemaQuick(
              "IntroductionReview", "批改自我介绍，original 及 language 必须与输入一致，不编造经历：" + c.body());
      default -> throw new IllegalArgumentException(op);
    };
  }

  private static String abbreviate(String text, int max) { // 缩短过长文本以控制输出长度。
    return text.length() <= max ? text : text.substring(0, max) + "…";
  }

  /**
   * 为公共课知识点生成「高频考点 / 易错点 / 背诵点」三条速记并写入目录缓存，供考点列表在讲解生成后复用。
   *
   * <p>考点速记是讲解的附加内容：模型不可用或响应不符合约定时只记录通用提示，不阻断主讲解。</p>
   *
   * @param knowledgeId 知识点标识
   * @param context 课程资料上下文，与主讲解使用同一份输入
   */
  private void generatePointNotes(String knowledgeId, String context) { // 为公共课知识点生成「高频考点 / 易错点 / 背诵点」三条速记并写入目录缓存，供考点列表在讲解生成后复用。
    try {
      JsonNode notes =
          model.withSchema(
              "Explanation",
              "请为这个知识点写三条考点速记：第一条是高频考点，第二条是易错点，第三条是背诵点；每条不超过 40 字，"
                  + "按顺序放进 steps 数组且恰好 3 项；summary 写一句总述；hints 留空；method 固定写「考点速记」。课程资料："
                  + context);
      JsonNode steps = notes.path("steps");
      catalog.rememberPointNote(knowledgeId, "highFrequency", steps.path(0).asText(""));
      catalog.rememberPointNote(knowledgeId, "errorProne", steps.path(1).asText(""));
      catalog.rememberPointNote(knowledgeId, "memorize", steps.path(2).asText(""));
    } catch (RuntimeException ignored) {
      // 考点速记失败时保留通用提示文字，讲解本身仍然返回。
    }
  }
}
