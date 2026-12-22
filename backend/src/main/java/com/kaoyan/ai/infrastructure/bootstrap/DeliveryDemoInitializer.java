package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.teaching.TeachingMapper;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.model.teaching.data.TeachingClass;
import com.kaoyan.ai.model.teaching.data.TeachingTask;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.analytics.AnalyticsService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.messaging.MessagingService;
import com.kaoyan.ai.service.plan.PlanService;
import com.kaoyan.ai.service.practice.PracticeService;
import com.kaoyan.ai.service.qa.QaService;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Additional, explicitly labelled samples for the isolated delivery environment. */
@Component
@Order(200)
@ConditionalOnProperty(name = "app.seed-delivery-demo", havingValue = "true")
public class DeliveryDemoInitializer implements ApplicationRunner {
  private static final String TEACHER = "10000000-0000-4000-8000-000000000009";
  private static final String CLASS = "a1000000-0000-4000-8000-000000000001";
  private static final String MARKER = "a1000000-0000-4000-8000-000000000002";
  private final RecordRepository db;
  private final UserAccountRepository accounts;
  private final IdentityMapper identities;
  private final TeachingMapper teaching;
  private final MessagingService messaging;
  private final PracticeService practice;
  private final PlanService plans;
  private final AnalyticsService analytics;
  private final QaService qa;
  private final EventService events;
  private final String password;

  public DeliveryDemoInitializer(RecordRepository db, UserAccountRepository accounts,
      IdentityMapper identities, TeachingMapper teaching, MessagingService messaging,
      PracticeService practice, PlanService plans, AnalyticsService analytics, QaService qa,
      EventService events, @Value("${app.local-student-password:}") String password) {
    this.db = db;
    this.accounts = accounts;
    this.identities = identities;
    this.teaching = teaching;
    this.messaging = messaging;
    this.practice = practice;
    this.plans = plans;
    this.analytics = analytics;
    this.qa = qa;
    this.events = events;
    this.password = password;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) throws Exception {
    if (!accounts.existsById(USER) || password.isBlank()) {
      throw new IllegalStateException("Delivery demo requires the seeded student account and password");
    }
    db.lockOwner(USER);
    if (db.find("notices", MARKER, "public").isPresent()) {
      activateDemoTeacherIfNeeded();
      return;
    }
    importSichuanCatalog();
    seedTeacher();
    seedPractice();
    seedPlanAndStudy();
    seedQa();
    seedInterviews();
    seedNotices();
  }

  private void importSichuanCatalog() throws Exception {
    // These are real records from the repository's 2023–2026 catalog, not invented colleges.
    try (var input = new BufferedReader(new InputStreamReader(
        new ClassPathResource("catalog/delivery-sichuan-2026.jsonl").getInputStream(), StandardCharsets.UTF_8))) {
      for (String line; (line = input.readLine()) != null;) {
        JsonNode program = parse(line);
        String programId = program.path("id").asText();
        if (db.find("programs", programId, "public").isEmpty()) db.create("programs", programId, "public", program);
      }
    }
  }

  private void seedTeacher() {
    if (!accounts.existsById(TEACHER)) {
      accounts.createTeacher(new UserAccount(TEACHER, "teacher1", "演示教师",
          new BCryptPasswordEncoder(12).encode(password)));
      activateDemoTeacherIfNeeded();
      teaching.insertClass(new TeachingClass(CLASS, TEACHER, "DEMO2027", "研途 AI 演示班", null, 0));
      for (String student : List.of(USER, SECOND)) {
        teaching.connect(TEACHER, student);
        teaching.joinClass(CLASS, student);
      }
      for (String title : List.of("数学导数复习", "英语词汇巩固", "政治理论辨析")) {
        String publication = id();
        teaching.insertPublication(publication, TEACHER, now(), null);
        String taskId = id();
        teaching.insertTask(new TeachingTask(taskId, TEACHER, USER, "【演示】" + title,
            "完成相关自编练习并整理知识点。", Instant.now().plus(5, ChronoUnit.DAYS).toString(),
            "pending", 1, now(), null, CLASS, false, publication));
        String event = events.publish(USER, "teaching.task.assigned", taskId, 1, obj("taskId", taskId));
        events.notify(USER, "teaching.task.assigned", taskId, title, "演示教师已布置复习任务。", event);
      }
    }
    JsonNode request = messaging.apply(SECOND, obj("userId", USER, "greeting", "【演示】一起复习考研吧！"));
    messaging.respond(USER, request.path("id").asText(), obj("accept", true));
    messaging.send(SECOND, USER, obj("clientId", id(), "content", "【演示】今天先完成数学练习，再复盘错题。"));
    messaging.send(USER, SECOND, obj("clientId", id(), "content", "【演示】好的，晚上一起交流复习进度。"));
    messaging.apply(TEACHER, obj("userId", USER, "greeting", "【演示】我是本班指导教师。"));
  }

  private void activateDemoTeacherIfNeeded() {
    var teacher = identities.lockUser(TEACHER);
    if (teacher != null && "!TEACHER_LOGIN_ONLY".equals(teacher.passwordHash())) {
      // The compatibility teacher repository stores the actual hash in teacher_accounts.
      // Email login requires the same hash on the common identity record.
      identities.markDevelopmentAccount(TEACHER, "teacher@example.test");
      identities.changePassword(TEACHER, identities.legacyTeacherHash(TEACHER));
    }
  }

  private void seedPractice() {
    if (!db.list("attempts", USER).isEmpty()) return;
    List<String> subjects = List.of(MATH, ENGLISH, POLITICS);
    for (int subject = 0; subject < subjects.size(); subject++) {
      for (int index = 0; index < 3; index++) {
        String version = String.format("51000000-0000-4000-8000-%012d", subject * 10 + index + 1);
        JsonNode session = practice.execute("op043", context(Map.of(), obj("type", "daily",
            "subjectId", subjects.get(subject), "knowledgeId", null, "difficulty", "medium", "questionId", version)));
        JsonNode expected = db.publicGet("questions", version).path("correctAnswer");
        String option = expected.path("optionId").asText();
        if (index == 0) option = option.equals("A") ? "B" : "A";
        practice.execute("op045", context(Map.of("id", session.path("id").asText()),
            obj("questionVersionId", version, "answer", obj("kind", "singleChoice", "optionId", option),
                "requestId", id(), "durationMs", 45000, "changed", false, "viewedExplanation", false)));
      }
    }
  }

  private void seedPlanAndStudy() {
    if (db.list("plans", USER).isEmpty()) {
      JsonNode profile = db.get("profiles", USER, USER);
      JsonNode draft = plans.generate(context(Map.of(), obj("targetDate", today().plusDays(14).toString(),
          "profileVersion", profile.path("version").asInt(), "dailyMinutes", 120, "baseline", arr())), null).path("plan");
      plans.execute("op053", context(Map.of("id", draft.path("id").asText()), obj("version", draft.path("version").asInt())));
    }
    if (db.list("study_events", USER).isEmpty()) {
      for (int day = 6; day >= 1; day--) {
        Instant end = Instant.now().minus(day, ChronoUnit.DAYS);
        analytics.execute("op071", context(Map.of(), obj("eventId", id(), "type", "practice",
            "startAt", end.minus(20L + (6 - day) * 10L, ChronoUnit.MINUTES).toString(),
            "endAt", end.toString(), "taskId", null, "focusSelfReport", 0.65 + (6 - day) * 0.03)));
      }
    }
  }

  private void seedQa() {
    if (!db.list("conversations", USER).isEmpty()) return;
    JsonNode conversation = qa.execute("op037", context(Map.of(), obj("subjectId", MATH)));
    ObjectNode message = qa.prepareMessage(context(Map.of("id", conversation.path("id").asText()),
        obj("subjectId", MATH, "contextVersion", 1, "text", "【演示】怎样复习幂函数求导？")));
    message.put("status", "completed");
    message.set("guidance", obj("steps", arr("识别幂函数形式。", "写出求导规则，再代入题目条件。"),
        "hints", arr("注意系数和指数同时变化。"), "method", "人工编写的演示学习提示",
        "sources", arr(), "modelVersion", "authored-demo-v1"));
    message.put("version", 2);
    db.update("qa_messages", message.path("id").asText(), USER, message, 1);
  }

  private void seedInterviews() {
    for (int i = 1; i <= 2; i++) {
      String interviewId = "a1000000-0000-4000-8000-00000000000" + (i + 2);
      if (db.find("interviews", interviewId, USER).isPresent()) continue;
      boolean english = i == 2;
      ObjectNode question = obj("id", id(), "text", english ? "Please introduce your research interests." : "请介绍一项熟悉的课程项目。", "audioFileId", null);
      ObjectNode turn = obj("kind", "interviewTurn", "id", id(), "interviewId", interviewId,
          "transcript", english ? "This is a sample introduction for interview practice." : "【演示回答】我曾完成一个课程项目，负责需求分析和功能验证。",
          "followup", obj("id", id(), "text", english ? "How did you evaluate it?" : "如何验证项目结果？", "audioFileId", null),
          "dimensions", arr(obj("name", "表达结构", "score", 8, "maxScore", 10, "feedback", "人工示例：先给结论，再补充过程和证据。")),
          "suggestions", arr("补充具体例子，区分个人贡献。"), "modelVersion", "authored-demo-v1");
      db.create("interviews", interviewId, USER, obj("id", interviewId, "programId", PROGRAM,
          "mode", english ? "english" : "professional", "language", english ? "en-US" : "zh-CN",
          "duration", 900, "status", "finished", "firstQuestion", question, "version", 2, "createdAt", now()));
      db.create("interview_turns", turn.path("id").asText(), USER, turn);
      db.create("interview_reports", interviewId, USER, obj("kind", "interviewReport", "interviewId", interviewId,
          "status", "completed", "turns", arr(turn), "dimensions", turn.path("dimensions"),
          "summary", "【人工演示报告】以下评分仅用于展示界面及评分结构。", "englishSuggestions", arr(),
          "rubricVersion", "authored-demo-v1", "version", 2));
    }
  }

  private void seedNotices() {
    if (db.find("news_follows", USER, USER).isEmpty()) db.create("news_follows", USER, USER,
        obj("programIds", arr(), "region", null, "year", 2027, "version", 1));
    createNotice("a1000000-0000-4000-8000-000000000006", "【演示】复试、调剂与分数线信息查询", "可先准备个人介绍、项目经历和专业基础。复试分数线和调剂安排请以研招网及院校官网公告为准。");
    createNotice("a1000000-0000-4000-8000-000000000007", "【演示】考试大纲、真题与英语作文复习", "核对报考科目的大纲版本，使用有明确出处的真题资料；英语作文可练习概括、论证和检查。本示例不提供未核实的官方大纲或真题。");
    createNotice(MARKER, "【演示】交付环境已初始化", "本地演示账号、模拟题、学习记录和教师班级已准备完成。");
  }

  private void createNotice(String noticeId, String title, String content) {
    ObjectNode notice = obj("id", noticeId, "title", title, "content", content, "programId", null,
        "region", null, "year", 2027, "category", "policy", "publishedAt", now(), "sources", arr(), "version", 1);
    db.create("notices", noticeId, "public", notice);
    db.create("notice_revisions", noticeId + ":1", "public", notice);
    String notification = id();
    String event = events.publish(USER, "policy.updated", noticeId, 1,
        obj("noticeId", noticeId, "notificationId", notification, "noticeVersion", 1));
    db.create("notifications", notification, USER, obj("id", notification, "eventId", event,
        "type", "policy.updated", "title", title, "content", content, "resourceId", noticeId,
        "read", false, "readAt", null, "createdAt", now(), "version", 1));
  }

  private static DomainContext context(Map<String, String> paths, JsonNode body) {
    return new DomainContext(USER, paths, obj(), body);
  }
}
