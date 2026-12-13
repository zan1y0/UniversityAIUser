/**
 * 文件说明：登录、JWT 会话恢复、令牌刷新轮换、超时和退出撤销的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.persistence.repository.UserAccountRepository;
import com.kaoyan.ai.service.auth.JwtService;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.*;

/**
 * 登录、JWT 会话恢复、令牌刷新轮换、超时和退出撤销的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code MockMvc mvc}；{@code com.kaoyan.ai.persistence.mapper.IdentityMapper accounts}；{@code com.kaoyan.ai.service.auth.EmailVerificationService codes}；{@code com.kaoyan.ai.service.auth.AccountMail mail}；{@code JdbcTemplate jdbc}；{@code JwtService jwtService}；{@code com.kaoyan.ai.api.contract.ContractRegistry contract}；{@code org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings}；{@code MockHttpSession session}；{@code Cookie cookie}。</p>
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:auth;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
    "app.seed-local=false"})
@AutoConfigureMockMvc
class AuthIntegrationTests {
  @Autowired MockMvc mvc;
  @Autowired com.kaoyan.ai.persistence.mapper.IdentityMapper accounts;
  @Autowired com.kaoyan.ai.service.auth.EmailVerificationService codes;
  @org.springframework.boot.test.mock.mockito.MockBean com.kaoyan.ai.service.auth.AccountMail mail;
  @Autowired JdbcTemplate jdbc;
  @Autowired JwtService jwtService;
  @Autowired com.kaoyan.ai.api.contract.ContractRegistry contract;
  @Autowired
  @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
  org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings;
  private static final String PASSWORD = "Study2026!";
  private final String name = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20) + "@example.test";
  private final String ip = UUID.randomUUID().toString();
  private MockHttpSession session;
  private String csrf;
  private Cookie cookie;
  private Cookie refreshCookie;

  /**
   * 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private void csrf() throws Exception { // 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
    var request = get("/api/v1/session/csrf");
    if (session != null) request.session(session);
    MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
    session = (MockHttpSession) result.getRequest().getSession(false);
    csrf = parse(result.getResponse().getContentAsString()).path("data").path("token").asText();
  }
  /**
   * 构造带测试会话、CSRF 和请求正文的写操作，并取得响应。
   *
   * @param route 接口或页面路由
   * @param body 请求正文或待写入的业务 JSON
   * @param expected 用于判定的标准答案
   * @return 处理得到的 {@code MvcResult} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private MvcResult write(String route, JsonNode body, int expected) throws Exception { // 构造带测试会话、CSRF 和请求正文的写操作，并取得响应。
    var request = post("/api/v1/auth/" + route).session(session).header("X-CSRF-Token", csrf)
        .with(r -> { r.setRemoteAddr(ip); return r; });
    if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    if (cookie != null) request.cookie(cookie);
    if (refreshCookie != null) request.cookie(refreshCookie);
    MvcResult result = mvc.perform(request).andExpect(status().is(expected)).andReturn();
    if (expected != 204) {
      String op = switch (route) { case "register" -> "op082"; case "login" -> "op083"; default -> "op085"; };
      contract.validate(contract.operation(op).path("responses").path(Integer.toString(expected))
          .path("content").path("application/json").path("schema"),
          parse(result.getResponse().getContentAsString()), 500);
    }
    return result;
  }
  /**
   * 构造满足注册契约的邮箱、验证码、口令和协议确认数据。
   *
   * @param nickname 测试用户显示名称
   * @return 处理得到的 {@code com.fasterxml.jackson.databind.node.ObjectNode} 对象，供调用链后续步骤使用
   */
  private com.fasterxml.jackson.databind.node.ObjectNode registration(String nickname) { // 构造满足注册契约的邮箱、验证码、口令和协议确认数据。
    org.mockito.Mockito.clearInvocations(mail);
    codes.send(com.kaoyan.ai.service.auth.EmailVerificationService.Purpose.REGISTER, name, "");
    var message = org.mockito.ArgumentCaptor.forClass(String.class);
    org.mockito.Mockito.verify(mail).send(org.mockito.ArgumentMatchers.eq(name), org.mockito.ArgumentMatchers.anyString(), message.capture());
    String code = java.util.regex.Pattern.compile("[0-9]{6}").matcher(message.getValue()).results()
        .findFirst().orElseThrow().group();
    return obj("email", name, "password", PASSWORD, "confirmPassword", PASSWORD, "displayName", nickname,
        "acceptedTerms", true, "code", code);
  }

  /**
   * 提交测试账号注册请求并保存返回的认证状态。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private void register() throws Exception { // 提交测试账号注册请求并保存返回的认证状态。
    csrf();
    var result = write("register", registration("萤火同学"), 201);
    cookie = result.getResponse().getCookie(JwtService.COOKIE);
    refreshCookie = result.getResponse().getCookie(JwtService.REFRESH_COOKIE);
    assertNotNull(cookie);
    assertTrue(cookie.isHttpOnly());
    assertEquals("/api/v1", cookie.getPath());
    assertTrue(result.getResponse().getHeader("Set-Cookie").contains("SameSite=Lax"));
    assertEquals(3, cookie.getValue().split("\\.").length);
    assertFalse(result.getResponse().getContentAsString().contains("password"));
    csrf();
  }

  /**
   * 验证注册后凭证能够恢复身份，退出后原 JWT 立即失效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void registerPersistRestoreAndLogoutRevokesJwt() throws Exception { // 验证注册后凭证能够恢复身份，退出后原 JWT 立即失效。
    register();
    var account = accounts.byEmail(name);
    assertNotEquals(PASSWORD, account.passwordHash());
    assertTrue(new BCryptPasswordEncoder().matches(PASSWORD, account.passwordHash()));
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.displayName").value("萤火同学"));
    mvc.perform(get("/api/v1/profile").cookie(cookie)).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.user.id").value(account.id()));
    Cookie replay = cookie;
    write("logout", null, 204);
    mvc.perform(get("/api/v1/auth/me").cookie(replay)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/profile").session(new MockHttpSession())).andExpect(status().isUnauthorized());
  }

  /**
   * 验证访问令牌过期后可轮换两类凭证，但不会延长刷新会话的绝对期限。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void refreshAfterAccessExpiryRotatesBothCredentialsWithoutExtendingAbsoluteLifetime() throws Exception { // 验证访问令牌过期后可轮换两类凭证，但不会延长刷新会话的绝对期限。
    register();
    String user = accounts.byEmail(name).id();
    var deadline = jdbc.queryForObject("SELECT refresh_expires_at FROM auth_tokens WHERE user_id=?", Timestamp.class, user);
    assertNotNull(refreshCookie);
    assertTrue(refreshCookie.isHttpOnly());
    assertFalse(jdbc.queryForObject("SELECT refresh_hash FROM auth_tokens WHERE user_id=?", String.class, user)
        .equals(refreshCookie.getValue()));
    jdbc.update("UPDATE auth_tokens SET expires_at=? WHERE user_id=?", Timestamp.from(Instant.now().minusSeconds(1)), user);
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
    Cookie oldAccess = cookie;
    Cookie oldRefresh = refreshCookie;
    var result = write("refresh", null, 204);
    cookie = result.getResponse().getCookie(JwtService.COOKIE);
    refreshCookie = result.getResponse().getCookie(JwtService.REFRESH_COOKIE);
    assertNotNull(cookie);
    assertNotEquals(oldAccess.getValue(), cookie.getValue());
    assertNotEquals(oldRefresh.getValue(), refreshCookie.getValue());
    assertEquals(deadline, jdbc.queryForObject("SELECT refresh_expires_at FROM auth_tokens WHERE user_id=?", Timestamp.class, user));
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/auth/me").cookie(oldAccess)).andExpect(status().isUnauthorized());
    // 已使用的刷新凭证再次出现，立即吊销当前会话，包括刚轮换的新 JWT。
    var replay = post("/api/v1/auth/refresh").session(session).header("X-CSRF-Token", csrf).cookie(oldRefresh);
    mvc.perform(replay).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
    write("refresh", null, 401);
  }

  /**
   * 验证刷新操作不能绕过会话空闲期限或绝对有效期。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void idleAndAbsoluteExpiryCannotBeBypassedByRefresh() throws Exception { // 验证刷新操作不能绕过会话空闲期限或绝对有效期。
    register();
    String user = accounts.byEmail(name).id();
    jdbc.update("UPDATE auth_tokens SET last_seen_at=? WHERE user_id=?", Timestamp.from(Instant.now().minusSeconds(1801)), user);
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
    write("refresh", null, 401);
    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id=?", Integer.class, user));
    var login = write("login", obj("email", name, "password", PASSWORD), 200);
    cookie = login.getResponse().getCookie(JwtService.COOKIE);
    refreshCookie = login.getResponse().getCookie(JwtService.REFRESH_COOKIE);
    csrf();
    jdbc.update("UPDATE auth_tokens SET refresh_expires_at=? WHERE user_id=?", Timestamp.from(Instant.now().minusSeconds(1)), user);
    write("refresh", null, 401);
  }

  /**
   * 验证后台校验不会续活空闲会话，正常认证请求会更新活跃时间。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void backgroundVerificationDoesNotKeepIdleSessionAliveButAuthenticatedRequestsDo() throws Exception { // 验证后台校验不会续活空闲会话，正常认证请求会更新活跃时间。
    register();
    String user = accounts.byEmail(name).id();
    Timestamp before = Timestamp.from(Instant.now().minusSeconds(60));
    jdbc.update("UPDATE auth_tokens SET last_seen_at=? WHERE user_id=?", before, user);
    Timestamp stored = jdbc.queryForObject("SELECT last_seen_at FROM auth_tokens WHERE user_id=?", Timestamp.class, user);
    jwtService.verify(cookie.getValue());
    assertEquals(stored, jdbc.queryForObject("SELECT last_seen_at FROM auth_tokens WHERE user_id=?", Timestamp.class, user));
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isOk());
    assertTrue(jdbc.queryForObject("SELECT last_seen_at FROM auth_tokens WHERE user_id=?", Timestamp.class, user).after(before));
  }

  /**
   * 验证访问令牌过期后仍可撤销刷新会话，重复退出保持幂等。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void logoutAfterAccessExpiryRevokesRefreshAndIsIdempotent() throws Exception { // 验证访问令牌过期后仍可撤销刷新会话，重复退出保持幂等。
    register();
    jdbc.update("UPDATE auth_tokens SET expires_at=? WHERE user_id=?", Timestamp.from(Instant.now().minusSeconds(1)), accounts.byEmail(name).id());
    var result = write("logout", null, 204);
    assertEquals(0, result.getResponse().getCookie(JwtService.REFRESH_COOKIE).getMaxAge());
    csrf();
    write("refresh", null, 401);
    write("logout", null, 204);
  }

  /**
   * 验证刷新需要 CSRF，账号认证版本变化会拒绝旧会话。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void refreshRequiresCsrfAndRejectsAccountVersionChanges() throws Exception { // 验证刷新需要 CSRF，账号认证版本变化会拒绝旧会话。
    register();
    mvc.perform(post("/api/v1/auth/refresh").session(session).cookie(refreshCookie)).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/auth/refresh").session(session).cookie(refreshCookie)
        .header("X-CSRF-Token", csrf).header("Origin", "https://attacker.example")).andExpect(status().isForbidden());
    jdbc.update("UPDATE app_users SET auth_version=auth_version+1 WHERE id=?", accounts.byEmail(name).id());
    write("refresh", null, 401);
  }

  /**
   * 验证注册后能够登录，并按规则处理重复显示名称等输入。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void loginAfterRegistrationAndDuplicateName() throws Exception { // 验证注册后能够登录，并按规则处理重复显示名称等输入。
    register();
    var duplicate = registration("重复");
    duplicate.put("email", name.toUpperCase());
    write("register", duplicate, 409);
    write("login", obj("email", name, "password", "wrongPass123"), 401);
    var result = write("login", obj("email", name.toUpperCase(), "password", PASSWORD), 200);
    Cookie latest = result.getResponse().getCookie(JwtService.COOKIE);
    mvc.perform(get("/api/v1/auth/me").cookie(latest)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
  }

  /**
   * 验证缺少 CSRF 或来源不可信的请求被拒绝。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsMissingCsrfAndUntrustedOrigins() throws Exception { // 验证缺少 CSRF 或来源不可信的请求被拒绝。
    csrf();
    var body = obj("email", name, "password", PASSWORD, "displayName", "测试").toString();
    mvc.perform(post("/api/v1/auth/register").session(session).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/auth/register").session(session).header("X-CSRF-Token", csrf)
        .header("Origin", "https://attacker.example").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isForbidden());
  }

  /**
   * 验证注入式输入不能改变查询语义，昵称按普通数据持久化。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsInjectionAndPersistsNicknameAsData() throws Exception { // 验证注入式输入不能改变查询语义，昵称按普通数据持久化。
    csrf();
    String injection = "x' OR 1=1 --";
    write("register", obj("email", injection, "password", PASSWORD, "displayName", "同学"), 422);
    write("login", obj("email", injection, "password", PASSWORD), 422);
    assertNull(accounts.byEmail(injection));
    String payload = "'); DROP TABLE app_users; --";
    write("register", registration(payload), 201);
    assertEquals(payload, accounts.byEmail(name).displayName());
    assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM app_users", Integer.class) > 0);
  }

  /**
   * 验证伪造、过期和未签名令牌不能通过认证。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsForgedExpiredAndUnsignedTokens() throws Exception { // 验证伪造、过期和未签名令牌不能通过认证。
    register();
    String token = cookie.getValue();
    String[] parts = token.split("\\.");
    String altered = parts[0] + "." + parts[1] + "." + (parts[2].charAt(0) == 'A' ? "B" : "A") + parts[2].substring(1);
    for (String invalid : new String[] {altered, "eyJhbGciOiJub25lIn0.e30.", "invalid"})
      mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + invalid)).andExpect(status().isUnauthorized());
    jdbc.update("UPDATE auth_tokens SET expires_at=? WHERE user_id=?", Timestamp.from(Instant.now().minusSeconds(1)), accounts.byEmail(name).id());
    mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
  }

  /**
   * 验证弱口令和不正确的输入类型被拒绝。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsWeakPasswordsAndWrongTypes() throws Exception { // 验证弱口令和不正确的输入类型被拒绝。
    csrf();
    for (String password : new String[] {"short", "onlyletters", "1234567890", "a1".repeat(37)})
      write("register", obj("email", name, "password", password, "confirmPassword", password,
          "displayName", "同学", "acceptedTerms", true, "code", "012345"), 422);
    write("register", obj("email", name, "password", 12345678, "displayName", "同学"), 422);
    assertNull(accounts.byEmail(name));
  }

  /**
   * 验证重新创建浏览器会话不能绕过来源登录尝试限制。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void limitsAttemptsAcrossNewSessions() throws Exception { // 验证重新创建浏览器会话不能绕过来源登录尝试限制。
    for (int i = 0; i < 11; i++) {
      session = null;
      csrf();
      write("login", obj("email", name, "password", "wrongPass123"), i < 10 ? 401 : 429);
    }
  }

  /**
   * 验证受保护接口在缺少登录身份时返回未认证。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void protectedEndpointsRequireAuthentication() throws Exception { // 验证受保护接口在缺少登录身份时返回未认证。
    mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/profile")).andExpect(status().isUnauthorized());
  }

  /**
   * 验证Controller 路由和 HTTP 方法与发布契约一致。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void controllerRoutesMatchPublishedContract() throws Exception { // 验证Controller 路由和 HTTP 方法与发布契约一致。
    JsonNode spec = com.kaoyan.ai.common.Jsons.MAPPER.readTree(
        new org.springframework.core.io.ClassPathResource("contract/openapi.json").getInputStream());
    java.util.Set<String> documented = new java.util.HashSet<>();
    spec.path("paths").fields().forEachRemaining(p -> p.getValue().fieldNames()
        .forEachRemaining(m -> documented.add(m.toUpperCase() + " " + p.getKey())));
    java.util.Set<String> implemented = new java.util.HashSet<>();
    mappings.getHandlerMethods().forEach((mapping, handler) -> {
      for (String path : mapping.getPatternValues())
        if (path.startsWith("/api/v1/"))
          for (var method : mapping.getMethodsCondition().getMethods())
            implemented.add(method.name() + " " + path);
    });
    assertEquals(documented, implemented);
  }

  /**
   * 验证认证请求不能携带契约之外的字段。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsUnknownAuthFields() throws Exception { // 验证认证请求不能携带契约之外的字段。
    csrf();
    write("register", obj("email", name, "password", PASSWORD, "displayName", "同学", "userId", name), 422);
    assertNull(accounts.byEmail(name));
  }

  /**
   * 验证JWT 身份下聊天附件上传满足契约并可按归属下载。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void jwtChatAttachmentMatchesContractAndCanBeDownloaded() throws Exception { // 验证JWT 身份下聊天附件上传满足契约并可按归属下载。
    register();
    byte[] bytes = "attachment contract test".getBytes(StandardCharsets.UTF_8);
    var result = mvc.perform(multipart("/api/v1/avatar/attachments")
        .file(new org.springframework.mock.web.MockMultipartFile("file", "notes.txt", "text/plain", bytes))
        .session(session).cookie(cookie).header("X-CSRF-Token", csrf))
        .andExpect(status().isCreated()).andReturn();
    JsonNode response = parse(result.getResponse().getContentAsString());
    contract.validate(contract.operation("op086").path("responses").path("201")
        .path("content").path("application/json").path("schema"), response, 500);
    String fileId = response.path("data").path("id").asText();
    mvc.perform(get("/api/v1/files/" + fileId).cookie(cookie)).andExpect(status().isOk())
        .andExpect(content().bytes(bytes));
    mvc.perform(delete("/api/v1/files/" + fileId).session(session).cookie(cookie)
        .header("X-CSRF-Token", csrf)).andExpect(status().isNoContent());
  }

  /**
   * 验证即使签名正确，过期、颁发者错误或受众错误的令牌仍被拒绝。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rejectsSignedExpiredWrongIssuerAndAudience() throws Exception { // 验证即使签名正确，过期、颁发者错误或受众错误的令牌仍被拒绝。
    register();
    var key = new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    JsonNode payload = parse(new String(java.util.Base64.getUrlDecoder().decode(cookie.getValue().split("\\.")[1]), StandardCharsets.UTF_8));
    for (String invalid : List.of("expired", "issuer", "audience")) {
      Instant now = Instant.now();
      var claims = JwtClaimsSet.builder().id(payload.path("jti").asText())
          .subject(payload.path("sub").asText()).issuedAt(now.minusSeconds(3600))
          .expiresAt(invalid.equals("expired") ? now.minusSeconds(120) : now.plusSeconds(1800))
          .issuer(invalid.equals("issuer") ? "attacker" : "university-ai-user")
          .audience(List.of(invalid.equals("audience") ? "other-app" : "university-ai-web")).build();
      String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
      mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }
  }
}
