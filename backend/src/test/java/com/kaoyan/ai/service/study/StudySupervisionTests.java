/**
 * 文件说明：学习模式持久化、提醒去重、专注计时及任务完成联动的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.service.study;

import static com.kaoyan.ai.common.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.KaoyanAiApplication;
import com.kaoyan.ai.persistence.entity.UserAccount;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.persistence.repository.UserAccountRepository;
import jakarta.servlet.http.Cookie;
import java.time.*;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 学习模式持久化、提醒去重、专注计时及任务完成联动的测试，验证正常流程、关键边界及回归行为。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code ReminderService scheduler}；{@code MockMvc mvc}；{@code UserAccountRepository users}；{@code RecordRepository db}；{@code StudySupervisionService study}；{@code Instant at}；{@code com.kaoyan.ai.persistence.mapper.IdentityMapper identities}。</p>
 */
@SpringBootTest(classes = KaoyanAiApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:study_supervision;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.seed-local=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class StudySupervisionTests {
  @Autowired ReminderService scheduler;
  @Autowired MockMvc mvc;
  @Autowired UserAccountRepository users;
  @Autowired RecordRepository db;
  @Autowired StudySupervisionService study;

  private static final String PASSWORD = "StudyMode2026!";
  private String user;
  private String planId;
  private String taskId;
  private Instant at;

  /**
   * 准备当前测试所需的账号、模拟依赖和初始业务数据。
   */
  @BeforeEach void setup() { // 准备当前测试所需的账号、模拟依赖和初始业务数据。
    user = account();
    planId = id();
    taskId = id();
    at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(900);
    db.create("profiles", user, user, obj("activePlanId", planId, "version", 1));
    db.create("plans", planId, user, obj("id", planId, "status", "active", "version", 1,
        "targetDate", today().plusDays(10).toString(), "tasks", arr(
            obj("id", taskId, "content", "英语长难句", "status", "pending", "minutes", 20,
                "scheduledDate", today().toString(), "completedAt", null, "version", 1))));
  }

  @Autowired com.kaoyan.ai.persistence.mapper.IdentityMapper identities;

  /**
   * 创建或查找单个测试账号并设置所需角色或口令。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String account() { // 创建或查找单个测试账号并设置所需角色或口令。
    String id = id();
    users.create(new UserAccount(id, "s_" + id.substring(0, 8), "督学验证",
        new BCryptPasswordEncoder(4).encode(PASSWORD)));
    identities.markDevelopmentAccount(id, "s_" + id.substring(0, 8) + "@example.test");
    return id;
  }

  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param session 当前兼容 HTTP 会话
   * @param cookie 调用方传入的 {@code cookie}（类型 {@code Cookie}），参与本方法说明的处理流程
   * @param csrf 测试请求需要携带的 CSRF 令牌
   */
  private record Client(MockHttpSession session, Cookie cookie, String csrf) {}

  /**
   * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
   *
   * @param owner 资源所属用户或 public 公开归属
   * @param ip 请求来源地址，用于发送或登录频率限制
   * @return 处理得到的 {@code Client} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private Client login(String owner, String ip) throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
    var token = mvc.perform(get("/api/v1/session/csrf").with(r -> { r.setRemoteAddr(ip); return r; }))
        .andReturn();
    var session = (MockHttpSession) token.getRequest().getSession(false);
    String csrf = data(token.getResponse().getContentAsString()).path("token").asText();
    var result = mvc.perform(post("/api/v1/auth/login").session(session).header("X-CSRF-Token", csrf)
        .with(r -> { r.setRemoteAddr(ip); return r; }).contentType(MediaType.APPLICATION_JSON)
        .content(obj("email", "s_" + owner.substring(0, 8) + "@example.test", "password", PASSWORD).toString()))
        .andReturn();
    assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
    var loginSession = (MockHttpSession) result.getRequest().getSession(false);
    Cookie cookie = result.getResponse().getCookie("AUTH_TOKEN");
    var fresh = mvc.perform(get("/api/v1/session/csrf").session(loginSession).cookie(cookie)).andReturn();
    return new Client(loginSession, cookie, data(fresh.getResponse().getContentAsString()).path("token").asText());
  }

  /**
   * 解析统一响应中的业务数据节点，供测试断言使用。
   *
   * @param raw 尚未规范化的原始输入
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode data(String raw) { // 解析统一响应中的业务数据节点，供测试断言使用。
     return parse(raw).path("data"); }

  /**
   * 读取测试用户当前学习模式响应。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private JsonNode getMode(Client c) throws Exception { // 读取测试用户当前学习模式响应。
    var response = mvc.perform(get("/api/v1/study-mode").session(c.session()).cookie(c.cookie())).andReturn().getResponse();
    assertEquals(200, response.getStatus());
    return data(response.getContentAsString());
  }

  /**
   * 为测试用户保存指定学习模式。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param mode 学习模式或处理模式
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private JsonNode putMode(Client c, String mode, int status) throws Exception { // 为测试用户保存指定学习模式。
    var response = mvc.perform(put("/api/v1/study-mode").session(c.session()).cookie(c.cookie())
        .header("X-CSRF-Token", c.csrf()).contentType(MediaType.APPLICATION_JSON).content(obj("mode", mode).toString()))
        .andReturn().getResponse();
    assertEquals(status, response.getStatus(), response.getContentAsString());
    return data(response.getContentAsString());
  }

  /**
   * 验证学习模式可跨登录持久化，且受用户归属约束。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void settingsPersistAcrossLoginsAndAreOwned() throws Exception { // 验证学习模式可跨登录持久化，且受用户归属约束。
    String other = account();
    var student = login(user, "198.18.1.1");
    assertEquals("GENTLE", getMode(student).path("mode").asText());
    for (String mode : new String[] {"SCHOLAR", "GENTLE", "STRICT"})
      assertEquals(mode, putMode(student, mode, 200).path("mode").asText());
    putMode(student, "UNKNOWN", 400);
    student = login(user, "198.18.1.2");
    assertEquals("STRICT", getMode(student).path("mode").asText());
    var otherStudent = login(other, "198.18.1.3");
    assertEquals("GENTLE", getMode(otherStudent).path("mode").asText());
    var legacy = mvc.perform(get("/api/v1/avatar/preferences").session(student.session()).cookie(student.cookie()))
        .andReturn().getResponse();
    assertEquals(200, legacy.getStatus());
    assertEquals("strict", data(legacy.getContentAsString()).path("mode").asText());
    assertEquals(401, mvc.perform(get("/api/v1/study-mode")).andReturn().getResponse().getStatus());

    var schedule = obj("action", "SCHEDULE", "scheduledAt", at.toString()).toString();
    for (var client : new Client[] {otherStudent, student}) {
      var updated = mvc.perform(put("/api/v1/study-supervision/tasks/{taskId}", taskId)
          .session(client.session()).cookie(client.cookie()).header("X-CSRF-Token", client.csrf())
          .contentType(MediaType.APPLICATION_JSON).content(schedule)).andReturn().getResponse();
      assertEquals(client == student ? 200 : 404, updated.getStatus(), updated.getContentAsString());
    }
    scheduler.remind();
    var state = mvc.perform(get("/api/v1/study-supervision").session(student.session()).cookie(student.cookie())
        .param("date", today().toString())).andReturn().getResponse();
    assertEquals(200, state.getStatus(), state.getContentAsString());
    assertEquals(taskId, data(state.getContentAsString()).path("reminders").get(0).path("taskId").asText());
  }

  /**
   * 为测试任务设置计划时间，控制提醒触发边界。
   *
   * @param when 测试或业务采用的指定时刻
   */
  private void schedule(Instant when) { // 为测试任务设置计划时间，控制提醒触发边界。
    study.act(user, taskId, obj("action", "SCHEDULE", "scheduledAt", when.toString()));
  }

  /**
   * 按测试时间执行督促扫描，避免依赖真实时钟等待。
   *
   * @param now 本次处理采用的当前时刻
   */
  private void scan(Instant now) { // 按测试时间执行督促扫描，避免依赖真实时钟等待。
    db.lockOwner(user);
    study.scan(user, db.get("plans", planId, user), now);
  }

  /**
   * 读取测试期间生成的提醒或事件，供去重和文案断言使用。
   *
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private int sent() { // 读取测试期间生成的提醒或事件，供去重和文案断言使用。
     return db.list("notifications", user).size(); }
  /**
   * 取得测试用户的督促状态，检查卡片、计时和任务动作结果。
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode state() { // 取得测试用户的督促状态，检查卡片、计时和任务动作结果。
     return study.state(user, today()); }

  /**
   * 验证定时提醒跳过仅日期及已取消任务，按真实优先级推荐。
   */
  @Test void scheduledJobSkipsDateOnlyAndCancelledTasksAndRecommendsRealPriority() { // 验证定时提醒跳过仅日期及已取消任务，按真实优先级推荐。
    db.create("reminder_preferences", user, user, obj("enabled", true, "time", "00:00", "mode", "strict"));
    var plan = db.get("plans", planId, user);
    ((ObjectNode) plan.path("tasks").get(0)).put("priority", 1);
    String recommended = id();
    String cancelled = id();
    plan.withArray("tasks").add(obj("id", recommended, "content", "高优先级阅读", "priority", 2,
        "status", "pending", "minutes", 30, "version", 1, "scheduledDate", today().toString()));
    plan.withArray("tasks").add(obj("id", cancelled, "content", "取消任务", "priority", 3,
        "status", "pending", "minutes", 30, "version", 1, "scheduledDate", today().toString()));
    plan.put("version", 2);
    db.update("plans", planId, user, plan, 1);
    study.act(user, cancelled, obj("action", "SCHEDULE", "scheduledAt", at.toString()));
    plan = db.get("plans", planId, user);
    ((ObjectNode) plan.path("tasks").get(2)).put("status", "cancelled");
    int planVersion = plan.path("version").asInt();
    plan.put("version", planVersion + 1);
    db.update("plans", planId, user, plan, planVersion);

    study.saveMode(user, "SCHOLAR");
    scheduler.remind();
    assertEquals(0, sent());
    schedule(at);
    scheduler.remind();
    scheduler.remind();
    assertEquals(1, sent());
    var card = state().path("reminders").get(0);
    assertEquals(recommended, card.path("taskId").asText());
    assertEquals(taskId, card.path("sourceTaskId").asText());
    assertEquals(30, card.path("minutes").asInt());
    study.act(user, recommended, obj("action", "START"));
    assertEquals(recommended, state().path("timers").get(0).path("id").asText());
    study.act(user, recommended, obj("action", "COMPLETE"));
    study.saveMode(user, "STRICT");
    assertTrue(state().path("feedback").path("text").asText().contains("待办：英语长难句"));
  }

  /**
   * 验证调整时间或切换模式后，提醒阈值和去重规则仍正确。
   */
  @Test void modeThresholdsAndDedupSurviveReschedulingAndModeChanges() { // 验证调整时间或切换模式后，提醒阈值和去重规则仍正确。
    schedule(at);
    scan(at.plusSeconds(599));
    assertEquals(0, sent());
    scan(at.plusSeconds(600));
    scan(at.plusSeconds(601));
    assertEquals(1, sent());
    assertEquals("START_FIVE", state().path("reminders").get(0).path("action").asText());
    study.saveMode(user, "STRICT");
    scan(at.plusSeconds(700));
    assertEquals(1, sent(), "首次已在第 5 分钟后发出，不补第二条");

    Instant changed = at.plusSeconds(1800);
    schedule(changed);
    scan(changed.minusSeconds(1));
    assertEquals(1, sent());
    scan(changed);
    scan(changed.plusSeconds(299));
    assertEquals(2, sent());
    scan(changed.plusSeconds(300));
    scan(changed.plusSeconds(700));
    assertEquals(3, sent());
    assertEquals(2, state().path("reminders").get(0).path("round").asInt());
    study.act(user, taskId, obj("action", "DISMISS", "scheduledAt", changed.toString(), "round", 2));
    assertTrue(state().path("reminders").isEmpty());

    Instant third = changed.plusSeconds(1800);
    schedule(third);
    study.saveMode(user, "SCHOLAR");
    scan(third.plusSeconds(299));
    assertEquals(3, sent());
    scan(third.plusSeconds(300));
    assertEquals(4, sent());
    study.saveMode(user, "STRICT");
    scan(third.plusSeconds(301));
    assertEquals(4, sent(), "第 5 分钟发出的首次提醒也不追加");
  }

  /**
   * 验证严管模式开始后停止后续提醒，切换模式保留专注计时。
   */
  @Test void strictStartStopsLaterRemindersAndModeChangesKeepTimer() { // 验证严管模式开始后停止后续提醒，切换模式保留专注计时。
    study.saveMode(user, "STRICT");
    schedule(at);
    scan(at);
    var card = state().path("reminders").get(0);
    assertEquals(taskId, card.path("taskId").asText());
    study.act(user, card.path("taskId").asText(), obj("action", "START"));
    var timer = state().path("timers").get(0);
    assertEquals(1200, Duration.between(Instant.parse(timer.path("focusStart").asText()),
        Instant.parse(timer.path("focusEnd").asText())).toSeconds());
    scan(at.plusSeconds(300));
    assertEquals(1, sent());
    study.saveMode(user, "GENTLE");
    assertEquals(timer, state().path("timers").get(0));
    assertTrue(state().path("reminders").isEmpty());
  }

  /**
   * 验证五分钟计时结束不会自动完成任务，显式完成与计划联动。
   */
  @Test void fiveMinutesExpireWithoutCompletingAndCompletionUsesPlan() { // 验证五分钟计时结束不会自动完成任务，显式完成与计划联动。
    schedule(at);
    scan(at.plusSeconds(600));
    study.act(user, taskId, obj("action", "START"));
    var timer = state().path("timers").get(0);
    assertEquals(300, Duration.between(Instant.parse(timer.path("focusStart").asText()),
        Instant.parse(timer.path("focusEnd").asText())).toSeconds());
    var metadata = db.get("study_supervision", "task:" + taskId, user);
    metadata.put("focusStart", at.toString());
    metadata.put("focusEnd", at.plusSeconds(300).toString());
    int version = metadata.path("version").asInt();
    metadata.put("version", version + 1);
    db.update("study_supervision", "task:" + taskId, user, metadata, version);

    assertEquals("pending", db.get("plans", planId, user).path("tasks").get(0).path("status").asText());
    study.act(user, taskId, obj("action", "STOP"));
    assertTrue(state().path("timers").get(0).path("focusStart").isNull());
    assertFalse(state().path("timers").get(0).path("focusEnd").isNull());
    assertEquals(5.0, db.list("study_events", user).get(0).path("effectiveMinutes").asDouble());
    study.act(user, taskId, obj("action", "CONTINUE"));
    study.act(user, taskId, obj("action", "COMPLETE"));
    study.saveMode(user, "SCHOLAR");
    assertTrue(state().path("feedback").path("text").asText().contains("实际学习 5 分钟"));
    assertTrue(state().path("timers").isEmpty());
    scan(at.plusSeconds(900));
    assertEquals(1, sent());
  }
}
