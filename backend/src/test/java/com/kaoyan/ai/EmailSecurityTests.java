/**
 * 文件说明：邮箱注册、验证码、密码重置、邀请、角色管理和会话撤销的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.service.auth.AccountMail;
import com.kaoyan.ai.service.auth.AdminAccounts;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 邮箱注册、验证码、密码重置、邀请、角色管理和会话撤销的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code MockMvc mvc}；{@code JdbcTemplate jdbc}；{@code IdentityMapper users}；{@code AdminAccounts admin}；{@code AccountMail mail}；{@code ConcurrentHashMap<String, String> codes}；{@code ConcurrentHashMap<String, String> links}；{@code com.kaoyan.ai.service.event.EventService eventService}。</p>
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:email-security;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.seed-local=false"})
@AutoConfigureMockMvc
class EmailSecurityTests {
  private static final String PASSWORD = "Test2026Strong!";
  private static final String REPLACEMENT = "Test2027Changed!";
  private static final String ADMIN = "admin@example.test";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired IdentityMapper users;
  @Autowired AdminAccounts admin;
  @MockBean AccountMail mail;
  private final ConcurrentHashMap<String,String> codes = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String,String> links = new ConcurrentHashMap<>();

  /**
   * 准备当前测试所需的账号、模拟依赖和初始业务数据。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @BeforeEach void setup() throws Exception { // 准备当前测试所需的账号、模拟依赖和初始业务数据。
    doAnswer(call -> {
      String email = call.getArgument(0);
      String content = call.getArgument(2);
      extract("[0-9]{6}(?=，)", content, codes, email);
      extract("(?<=#token=)[A-Za-z0-9_-]{43}", content, links, email);
      return null;
    }).when(mail).send(anyString(), anyString(), anyString());
    if (!users.bootstrapCompleted()) {
      admin.bootstrap(ADMIN, PASSWORD, "管理员");
      Client client = new Client();
      client.csrf();
      client.call("POST", "/auth/login", obj("email",ADMIN,"password",PASSWORD),401);
      jdbc.update("DELETE FROM email_send_quota");
      String token = links.get(ADMIN);
      assertNotNull(token);
      assertTrue(client.call("POST","/auth/invitation/check",obj("token",token),200).path("bootstrap").asBoolean());
      client.call("POST","/auth/email/code",obj("purpose","ACTIVATE","token",token),202);
      client.call("POST","/auth/invitation/activate",
          obj("token",token,"code",awaitCode(ADMIN),"password",PASSWORD,"confirmPassword",PASSWORD,"legacyPassword",PASSWORD),204);
      assertTrue(users.bootstrapCompleted());
    }
  }

  /**
   * 从模拟邮件或响应文本中提取验证码、邀请令牌等测试数据。
   *
   * @param pattern 待提取验证码或令牌的正则表达式
   * @param value 待校验、转换或保存的值
   * @param into 用于收集结果的目标集合或对象
   * @param email 待查询、注册、验证或变更的邮箱
   */
  private void extract(String pattern, String value, ConcurrentHashMap<String,String> into, String email) { // 从模拟邮件或响应文本中提取验证码、邀请令牌等测试数据。
    var matcher = Pattern.compile(pattern).matcher(value);
    if (matcher.find()) into.put(email,matcher.group());
  }

  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  private final class Client {
    final String source = UUID.randomUUID().toString();
    MockHttpSession session;
    Cookie cookie;
    String csrf;
    /**
     * 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
     *
     * @param method HTTP 请求方法
     * @param route 接口或页面路由
     * @param body 请求正文或待写入的业务 JSON
     * @param expected 用于判定的标准答案
     * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
     * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
     */
    JsonNode call(String method, String route, JsonNode body, int expected) throws Exception { // 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
      var result = perform(method, route, body);
      int status = result.getResponse().getStatus();
      String response = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
      assertEquals(expected,status,method + " " + route + " " + response);
      return response.isEmpty() ? null : parse(response).path("data");
    }
    /**
     * 使用 MockMvc 执行已构造请求，更新测试客户端认证和响应状态。
     *
     * @param method HTTP 请求方法
     * @param route 接口或页面路由
     * @param body 请求正文或待写入的业务 JSON
     * @return 处理得到的 {@code org.springframework.test.web.servlet.MvcResult} 对象，供调用链后续步骤使用
     * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
     */
    org.springframework.test.web.servlet.MvcResult perform(String method, String route, JsonNode body) throws Exception { // 使用 MockMvc 执行已构造请求，更新测试客户端认证和响应状态。
      var request = request(HttpMethod.valueOf(method),"/api/v1" + route)
          .with(r -> { r.setRemoteAddr(source); return r; });
      if (session != null) request.session(session);
      if (cookie != null) request.cookie(cookie);
      if (csrf != null) request.header("X-CSRF-Token", csrf);
      if (body != null) request.contentType("application/json").content(body.toString());
      var result = mvc.perform(request).andReturn();
      session = (MockHttpSession) result.getRequest().getSession(false);
      var updated = result.getResponse().getCookie("AUTH_TOKEN");
      if (updated != null) cookie = updated.getMaxAge() == 0 ? null : updated;
      return result;
    }
    /**
     * 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
     *
     * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
     */
    void csrf() throws Exception { // 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
       csrf = call("GET","/session/csrf",null,200).path("token").asText(); }
    /**
     * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
     *
     * @param email 待查询、注册、验证或变更的邮箱
     * @param password 待验证或加密的口令，禁止记录原文
     * @param legacy 是否按历史兼容结构执行
     * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
     */
    void login(String email, String password, boolean legacy) throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
      csrf();
      call("POST",legacy ? "/session/login" : "/auth/login",obj("email",email,"password",password),200);
      csrf();
    }
  }

  /**
   * 为测试生成独立邮箱地址，避免唯一约束冲突。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String mailbox() { // 为测试生成独立邮箱地址，避免唯一约束冲突。
     return "test-" + id() + "@example.test"; }

  /**
   * 构造满足注册契约的邮箱、验证码、口令和协议确认数据。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @param code 业务错误码或待验证编码
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode registration(String email, String code) { // 构造满足注册契约的邮箱、验证码、口令和协议确认数据。
    return obj("email",email,"code",code,"password",PASSWORD,"confirmPassword",PASSWORD,
        "displayName","学生","acceptedTerms",true);
  }

  /**
   * 创建或获取测试学生账号及其认证客户端。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @return 处理得到的 {@code Client} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private Client student(String email) throws Exception { // 创建或获取测试学生账号及其认证客户端。
    var client = new Client();
    client.csrf();
    client.call("POST","/auth/email/code",obj("purpose","REGISTER","email",email),202);
    client.call("POST","/auth/register",registration(email,codes.get(email)),201);
    client.csrf();
    return client;
  }

  /**
   * 验证普通注册只授予学生角色，并发重复注册被唯一约束保护。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void registersOnlyStudentsAndRejectsDuplicateConcurrentSubmission() throws Exception { // 验证普通注册只授予学生角色，并发重复注册被唯一约束保护。
    String email = mailbox();
    var first = new Client(); var second = new Client();
    first.csrf(); second.csrf();
    first.call("POST","/auth/register",registration(email,"000000"),422);
    first.call("POST","/auth/email/code",obj("purpose","REGISTER","email",email),202);
    second.call("POST","/auth/email/code",obj("purpose","REGISTER","email",email),429);
    var body = registration(email,codes.get(email));
    for (String role : new String[]{"TEACHER","ADMIN"}) {
      var forged = (com.fasterxml.jackson.databind.node.ObjectNode) body.deepCopy();
      forged.put("role",role);
      first.call("POST","/auth/register",forged,422);
    }
    try (var threads = new ClosingExecutor()) {
      var a = threads.executor.submit(() -> first.perform("POST","/auth/register",body).getResponse().getStatus());
      var b = threads.executor.submit(() -> second.perform("POST","/auth/register",body).getResponse().getStatus());
      var statuses = java.util.stream.Stream.of(a.get(),b.get()).sorted().toList();
      assertEquals(201,statuses.get(0));
      assertTrue(java.util.List.of(409,422).contains(statuses.get(1)));
    }
    var login = new Client();
    login.login(email.toUpperCase(),PASSWORD,false);
    assertEquals("STUDENT",login.call("GET","/auth/me",null,200).path("activeRole").asText());
    login.call("GET","/teacher/students",null,403);
    login.call("GET","/admin/users",null,403);
  }

  /**
   * 验证重置密码后旧 JWT、兼容会话及事件订阅失效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void resetsPasswordAndRevokesJwtSessionAndEventSubscription() throws Exception { // 验证重置密码后旧 JWT、兼容会话及事件订阅失效。
    String email = mailbox();
    Client jwt = student(email);
    Client session = new Client();
    session.login(email,PASSWORD,true);
    var stream = jwt.perform("GET","/events",null);
    assertTrue(stream.getRequest().isAsyncStarted());
    jdbc.update("DELETE FROM email_send_quota");
    codes.remove(email);
    var publicClient = new Client(); publicClient.csrf();
    publicClient.call("POST","/auth/email/code",obj("purpose","RESET","email",mailbox()),202);
    publicClient.call("POST","/auth/email/code",obj("purpose","RESET","email",email),202);
    String challenge = awaitCode(email);
    String wrong = "000000".equals(challenge) ? "999999" : "000000";
    var body = obj("email",email,"code",wrong,"password",REPLACEMENT,"confirmPassword",REPLACEMENT);
    publicClient.call("POST","/auth/password/reset",body,422);
    body.put("code",challenge);
    publicClient.call("POST","/auth/password/reset",body,204);
    publicClient.call("POST","/auth/password/reset",body,422);
    String event = publishFor(users.byEmail(email).id());
    eventService.deliver();
    stream.getAsyncResult(3000);
    assertFalse(stream.getResponse().getContentAsString().contains(event));
    jwt.call("GET","/events",null,401);
    jwt.call("GET","/auth/me",null,401);
    session.call("GET","/auth/me",null,401);
    publicClient.call("POST","/auth/login",obj("email",email,"password",PASSWORD),401);
    publicClient.login(email,REPLACEMENT,false);
  }

  /**
   * 验证已登录用户修改密码需要先通过当前密码校验，成功后旧会话全部失效且只能用新密码登录。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void changesPasswordWhenSignedInAndRevokesAllSessions() throws Exception { // 验证已登录用户修改密码及旧会话撤销。
    String email = mailbox();
    Client current = student(email);
    Client legacy = new Client();
    legacy.login(email,PASSWORD,true);
    var guest = new Client(); guest.csrf();
    guest.call("POST","/auth/password/change",
        obj("currentPassword",PASSWORD,"password",REPLACEMENT,"confirmPassword",REPLACEMENT),401);
    current.call("POST","/auth/password/change",
        obj("currentPassword","WrongPass2026!","password",REPLACEMENT,"confirmPassword",REPLACEMENT),401);
    current.call("POST","/auth/password/change",
        obj("currentPassword",PASSWORD,"password","short","confirmPassword","short"),422);
    current.call("POST","/auth/password/change",
        obj("currentPassword",PASSWORD,"password",REPLACEMENT,"confirmPassword",REPLACEMENT + "x"),422);
    current.call("POST","/auth/password/change",
        obj("currentPassword",PASSWORD,"password",PASSWORD,"confirmPassword",PASSWORD),422);
    current.call("POST","/auth/password/change",
        obj("currentPassword",PASSWORD,"password",REPLACEMENT,"confirmPassword",REPLACEMENT),204);
    current.call("GET","/auth/me",null,401);
    legacy.call("GET","/auth/me",null,401);
    var login = new Client(); login.csrf();
    login.call("POST","/auth/login",obj("email",email,"password",PASSWORD),401);
    login.login(email,REPLACEMENT,false);
    login.call("GET","/auth/me",null,200);
  }

  /**
   * 验证过期或尝试次数耗尽的密码重置挑战被拒绝。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsExpiredAndExhaustedResetChallenges() throws Exception { // 验证过期或尝试次数耗尽的密码重置挑战被拒绝。
    String email = mailbox();
    student(email);
    Client client = new Client(); client.csrf();
    jdbc.update("DELETE FROM email_send_quota");
    codes.remove(email);
    client.call("POST","/auth/email/code",obj("purpose","RESET","email",email),202);
    String first = awaitCode(email);
    jdbc.update("UPDATE email_challenges SET expires_at=? WHERE purpose='RESET' AND email=?",
        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)),email);
    var body = obj("email",email,"code",first,"password",REPLACEMENT,"confirmPassword",REPLACEMENT);
    client.call("POST","/auth/password/reset",body,422);
    jdbc.update("DELETE FROM email_send_quota");
    codes.remove(email);
    client.call("POST","/auth/email/code",obj("purpose","RESET","email",email),202);
    String correct = awaitCode(email);
    body.put("code", "000000".equals(correct) ? "999999" : "000000");
    for (int i=0; i<5; i++) client.call("POST","/auth/password/reset",body,422);
    body.put("code",correct);
    client.call("POST","/auth/password/reset",body,422);
    client.login(email,PASSWORD,false);
  }

  /**
   * 验证验证新邮箱后更改账号邮箱，并撤销旧凭证。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void changesVerifiedEmailAndRevokesOldCredentials() throws Exception { // 验证验证新邮箱后更改账号邮箱，并撤销旧凭证。
    String before = mailbox(), after = mailbox();
    Client current = student(before);
    String user = users.byEmail(before).id();
    current.call("POST","/auth/email/change-code",obj("email",after,"currentPassword","WrongPass2026!"),401);
    current.call("POST","/auth/email/change-code",obj("email",after,"currentPassword",PASSWORD),202);
    var change = obj("email",after,"currentPassword",PASSWORD,"code",awaitCode(after));
    current.call("POST","/auth/email/change",change,204);
    current.call("GET","/auth/me",null,401);
    assertNull(users.byEmail(before));
    assertEquals(user,users.byEmail(after).id());
    verify(mail).send(eq(before),eq("研途 AI 邮箱变更通知"),anyString());
    var login = new Client(); login.csrf();
    login.call("POST","/auth/login",obj("email",before,"password",PASSWORD),401);
    login.login(after,PASSWORD,false);
  }

  /**
   * 等待模拟邮件投递并提取验证码，供异步邮件流程断言使用。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   * @throws InterruptedException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private String awaitCode(String email) throws InterruptedException { // 等待模拟邮件投递并提取验证码，供异步邮件流程断言使用。
    for (int n=0; n<100 && !codes.containsKey(email); n++) Thread.sleep(20);
    assertNotNull(codes.get(email));
    return codes.get(email);
  }

  /**
   * 验证历史邮箱绑定保留用户 ID 和私有记录，不合并不同邮箱账号。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void legacyBindingPreservesIdAndPrivateRecordsWithoutMergingEmails() throws Exception { // 验证历史邮箱绑定保留用户 ID 和私有记录，不合并不同邮箱账号。
    Client operator = new Client(); operator.login(ADMIN,PASSWORD,false);
    String id = id(), other = id(), resource = id(), email = mailbox();
    String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode(PASSWORD);
    for (String user : new String[]{id,other}) {
      jdbc.update("INSERT INTO app_users(id,login_name,display_name,password_hash) VALUES(?,?,?,?)",
          user,"legacy-" + user,"历史学生",hash);
      jdbc.update("INSERT INTO sys_user_roles(user_id,role_code) VALUES(?,'STUDENT')",user);
    }
    jdbc.update("INSERT INTO conversations(id,owner_id,version,payload) VALUES(?,?,1,'{}')",resource,id);
    assertTrue(operator.call("GET","/admin/users/legacy",null,200).path("items").toString().contains(id));
    JsonNode request = obj("email",email,"reason","核对历史账号","version",userVersion(operator,id));
    operator.call("POST","/admin/users/" + id + "/legacy-binding",request,202);
    operator.call("POST","/admin/users/" + other + "/legacy-binding",
        obj("email",email,"reason","核对历史账号","version",userVersion(operator,other)),409);
    String token = links.get(email);
    var client = new Client(); client.csrf();
    assertTrue(client.call("POST","/auth/invitation/check",obj("token",token),200).path("legacy").asBoolean());
    jdbc.update("DELETE FROM email_send_quota");
    client.call("POST","/auth/email/code",obj("purpose","ACTIVATE","token",token),202);
    var body = obj("token",token,"code",awaitCode(email),"password",REPLACEMENT,
        "confirmPassword",REPLACEMENT,"legacyPassword","Incorrect2026!");
    client.call("POST","/auth/invitation/activate",body,422);
    body.put("legacyPassword",PASSWORD);
    client.call("POST","/auth/invitation/activate",body,204);
    client.login(email,REPLACEMENT,false);
    assertEquals(id,client.call("GET","/auth/me",null,200).path("id").asText());
    assertEquals(id,jdbc.queryForObject("SELECT owner_id FROM conversations WHERE id=?",String.class,resource));
    assertNull(users.byId(other).email());
  }

  /**
   * 验证过期或撤销邀请被拒绝，邮件失败有明确反馈。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsExpiredAndRevokedInvitationsAndReportsMailFailure() throws Exception { // 验证过期或撤销邀请被拒绝，邮件失败有明确反馈。
    Client operator = new Client(); operator.login(ADMIN,PASSWORD,false);
    Client publicUser = new Client(); publicUser.csrf();
    String email = mailbox();
    var input = obj("email",email,"displayName","指导老师","reason","测试撤销");
    operator.call("POST","/admin/teachers",input,201);
    String first = links.get(email);
    jdbc.update("UPDATE account_invitations SET expires_at=? WHERE email=?",
        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)),email);
    publicUser.call("POST","/auth/invitation/check",obj("token",first),422);
    jdbc.update("DELETE FROM email_send_quota");
    String teacherId = users.byEmail(email).id();
    String userPath = "/admin/users/" + teacherId + "/invitation/";
    operator.call("POST",userPath + "resend",obj("reason","重发测试","version",userVersion(operator,teacherId)),202);
    String second = links.get(email);
    assertNotEquals(first,second);
    operator.call("POST",userPath + "cancel",obj("reason","撤销测试","version",userVersion(operator,teacherId)),200);
    publicUser.call("POST","/auth/invitation/check",obj("token",second),422);

    String failed = mailbox();
    doThrow(new com.kaoyan.ai.common.exception.ApiException(503,"MAIL_UNAVAILABLE","测试发送失败"))
        .when(mail).send(eq(failed),anyString(),anyString());
    input.put("email",failed);
    operator.call("POST","/admin/teachers",input,503);
    assertEquals("FAILED",users.invitationByUser(users.byEmail(failed).id()).get("status"));
  }

  /**
   * 验证角色权限变更对已有令牌生效，失权订阅停止推送。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void revokesPermissionFromExistingTokenAndStopsEventDelivery() throws Exception { // 验证角色权限变更对已有令牌生效，失权订阅停止推送。
    Client operator = new Client(); operator.login(ADMIN,PASSWORD,false);
    Client student = student(mailbox());
    var stream = student.perform("GET","/events",null);
    assertTrue(stream.getRequest().isAsyncStarted());
    var roles = operator.call("GET","/admin/roles",null,200).path("items");
    var original = java.util.stream.StreamSupport.stream(roles.spliterator(),false)
        .filter(role -> role.path("code").asText().equals("STUDENT")).findFirst().orElseThrow().path("permissions");
    var revoked = arr();
    original.forEach(permission -> {
      if (!"student:study:use".equals(permission.asText())) revoked.add(permission);
    });
    try {
      operator.call("PUT","/admin/roles/STUDENT/permissions",
          obj("permissions",revoked,"reason","验证即时撤销","version",roleVersion(operator,"STUDENT")),200);
      student.call("GET","/events",null,403);
      String event = publishFor(student.call("GET","/auth/me",null,200).path("id").asText());
      eventService.deliver();
      stream.getAsyncResult(3000);
      assertFalse(stream.getResponse().getContentAsString().contains(event));
    } finally {
      operator.call("PUT","/admin/roles/STUDENT/permissions",
          obj("permissions",original,"reason","恢复测试数据","version",roleVersion(operator,"STUDENT")),200);
    }
  }

  private int userVersion(Client operator, String id) throws Exception { // 读取管理端用户详情中的乐观锁版本。
    return operator.call("GET","/admin/users/" + id,null,200).path("version").asInt();
  }

  /**
   * 读取角色目录中指定角色的乐观锁版本。
   *
   * @param operator 具备角色查看权限的管理客户端
   * @param code 角色编码
   * @return 该角色当前版本
   */
  private int roleVersion(Client operator, String code) throws Exception { // 读取管理端角色列表中的乐观锁版本。
    for (JsonNode role : operator.call("GET","/admin/roles",null,200).path("items"))
      if (code.equals(role.path("code").asText())) return role.path("version").asInt();
    throw new AssertionError("角色不存在：" + code);
  }

  @Autowired com.kaoyan.ai.service.event.EventService eventService;
  /**
   * 为目标用户写入或发布测试事件，验证订阅权限和推送行为。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String publishFor(String user) { // 为目标用户写入或发布测试事件，验证订阅权限和推送行为。
    String task = id();
    eventService.publish(user,"teaching.task.assigned",task,1,obj("taskId",task));
    return task;
  }

  /**
   * 验证教师邀请可正常激活，但不能重复使用或由无权限账号发放。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void issuesTeacherInvitationAndRejectsReuseAndUnprivilegedCalls() throws Exception { // 验证教师邀请可正常激活，但不能重复使用或由无权限账号发放。
    Client operator = new Client(); operator.login(ADMIN,PASSWORD,false);
    String email = mailbox();
    var teacher = obj("email",email,"displayName","指导老师","reason","测试教师开通");
    operator.call("POST","/admin/teachers",teacher,201);
    operator.call("GET","/admin/users",null,200);
    operator.call("POST","/admin/teachers",teacher,409);
    String token = links.get(email);
    assertNotNull(token);
    var client = new Client(); client.csrf();
    client.call("POST","/auth/login",obj("email",email,"password",PASSWORD),401);
    client.call("POST","/auth/invitation/check",obj("token",token),200);
    // Account creation and activation share the production mailbox cooldown.
    jdbc.update("DELETE FROM email_send_quota");
    client.call("POST","/auth/email/code",obj("purpose","ACTIVATE","token",token),202);
    var activation = obj("token",token,"code",codes.get(email),"password",PASSWORD,"confirmPassword",PASSWORD);
    client.call("POST","/auth/invitation/activate",activation,204);
    client.call("POST","/auth/invitation/activate",activation,422);
    client.login(email,PASSWORD,false);
    client.call("GET","/teacher/students",null,200);
    client.call("GET","/admin/users",null,403);
    client.call("POST","/admin/teachers",teacher,403);
    operator.call("GET","/qa/conversations/" + id() + "/messages",null,403);
    operator.call("GET","/admin/audit",null,200);
  }

  /**
   * 验证禁止移除最后有效管理员，停用账号后旧会话失效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void preventsLastAdministratorLossAndRevokesDisabledAccounts() throws Exception { // 验证禁止移除最后有效管理员，停用账号后旧会话失效。
    Client operator = new Client(); operator.login(ADMIN,PASSWORD,false);
    String adminId = users.byEmail(ADMIN).id();
    operator.call("POST","/admin/users/" + adminId + "/disable",
        obj("reason","安全测试","version",userVersion(operator,adminId)),409);
    operator.call("PUT","/admin/roles/ADMIN/permissions",
        obj("permissions",arr("role:assign"),"reason","安全测试","version",roleVersion(operator,"ADMIN")),409);
    operator.call("PUT","/admin/roles/ADMIN/permissions",obj("permissions",
        arr("role:assign","permission:assign","user:enable","student:study:use"),"reason","安全测试",
        "version",roleVersion(operator,"ADMIN")),403);
    String email = mailbox();
    Client student = student(email);
    String studentId = users.byEmail(email).id();
    String path = "/admin/users/" + studentId;
    operator.call("PUT",path + "/roles",
        obj("roles",arr("STUDENT","TEACHER"),"reason","安全测试","version",userVersion(operator,studentId)),200);
    student.call("GET","/auth/me",null,401);
    student.login(email,PASSWORD,false);
    student.call("POST","/auth/workspace",obj("workspace","STUDENT"),200);
    student.csrf();
    operator.call("POST",path + "/disable",
        obj("reason","安全测试","version",userVersion(operator,studentId)),200);
    student.call("GET","/auth/me",null,401);
    var login = new Client(); login.csrf();
    login.call("POST","/auth/login",obj("email",email,"password",PASSWORD),401);
    operator.call("POST",path + "/enable",
        obj("reason","安全测试","version",userVersion(operator,studentId)),200);
    student.call("GET","/auth/me",null,401);
  }

  /**
   * 可由测试控制关闭时机的执行器，用于验证异步邮件或任务清理。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  private static final class ClosingExecutor implements AutoCloseable {
    final java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(2);
    /**
     * 关闭测试执行器或资源，停止测试创建的后台处理。
     */
    @Override public void close() { // 关闭测试执行器或资源，停止测试创建的后台处理。
       executor.shutdownNow(); }
  }
}
