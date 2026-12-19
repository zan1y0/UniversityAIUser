/**
 * 文件说明：传输加密、握手令牌与安全响应头的集成测试，验证加密登录、篡改/过期拒绝及超限拒绝。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import com.kaoyan.ai.security.crypto.AesGcm;
import com.kaoyan.ai.security.crypto.TransportCipher;
import com.kaoyan.ai.service.exam.ExamDeadlineService;
import com.kaoyan.ai.service.job.JobRecovery;
import com.kaoyan.ai.service.job.JobWorker;
import com.kaoyan.ai.service.job.PolicyImportService;
import com.kaoyan.ai.service.study.ReminderService;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

/**
 * 传输加密集成测试：握手、加密登录成功、令牌缺失/篡改/过期、请求体超限以及安全响应头。
 * <p>测试范围：只覆盖 @DecryptBody 写入口与安全过滤链的公开行为，不依赖真实 Redis 或消息队列。</p>
 */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:transport;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "app.seed-local=false", "app.mq.enabled=false", "app.cache.redis-enabled=false"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Transactional
class SecurityTransportIntegrationTests {
  @MockBean JobRecovery recovery;
  @MockBean JobWorker worker;
  @MockBean ExamDeadlineService deadline;
  @MockBean ReminderService reminder;
  @MockBean PolicyImportService policy;
  @Autowired MockMvc mvc;
  @Autowired UserAccountRepository users;
  @Autowired IdentityMapper identities;
  @Autowired TransportCipher transport;
  String user;
  static final String PASSWORD="TransportTest2026!";
  static final String HANDSHAKE="/api/v1/security/handshake";

  /**
   * 当前测试的会话状态，保存 SESSION、认证 Cookie 与 CSRF。
   */
  static class Client {
    MockHttpSession session;
    Cookie cookie;
    String csrf;
  }

  /**
   * 创建带开发邮箱的测试账号，供加密登录使用。
   *
   * @param user 用户 ID
   * @return 测试账号 ID
   */
  String account(String user) { // 创建带开发邮箱的测试账号。
    String name="sec_"+user.substring(0,8);
    users.create(new UserAccount(user,name,name,new BCryptPasswordEncoder(4).encode(PASSWORD)));
    identities.markDevelopmentAccount(user,user+"@example.test");
    return user;
  }

  /**
   * 按需发起请求并断言状态码，同时记录会话与认证 Cookie。
   *
   * @param c 客户端会话状态
   * @param method HTTP 方法
   * @param path 以 /api/v1 开头的完整路径
   * @param body 请求正文
   * @param headers 额外请求头（键值成对）
   * @return 请求结果
   * @throws Exception 当 MockMvc 调用失败时抛出
   */
  MvcResult call(Client c, String method, String path, String body, int expected, String... headers) throws Exception { // 发起请求并断言状态码。
    var req=MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method),path);
    if (c.session!=null) req.session(c.session);
    if (c.cookie!=null) req.cookie(c.cookie);
    if (c.csrf!=null) req.header("X-CSRF-Token",c.csrf);
    if (body!=null) req.contentType(MediaType.APPLICATION_JSON).content(body);
    for (int i=0;i+1<headers.length;i+=2) req.header(headers[i],headers[i+1]);
    var result=mvc.perform(req).andReturn();
    assertEquals(expected,result.getResponse().getStatus(),path+": "+result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    c.session=(MockHttpSession)result.getRequest().getSession(false);
    if (result.getResponse().getCookie("AUTH_TOKEN")!=null) c.cookie=result.getResponse().getCookie("AUTH_TOKEN");
    return result;
  }

  /**
   * 获取新的 CSRF 令牌并保存到客户端状态。
   *
   * @param c 客户端会话状态
   * @return CSRF 令牌
   * @throws Exception 当 MockMvc 调用失败时抛出
   */
  String csrf(Client c) throws Exception { // 获取新的 CSRF 令牌。
    c.csrf=parse(call(c,"GET","/api/v1/session/csrf",null,200).getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("token").asText();
    return c.csrf;
  }

  /**
   * 执行握手并返回数据节点。
   *
   * @return 含 token/key/algorithm/ttlSeconds 的数据节点
   * @throws Exception 当 MockMvc 调用失败时抛出
   */
  JsonNode handshake() throws Exception { // 执行握手并返回数据节点。
    return parse(call(new Client(),"GET",HANDSHAKE,null,200).getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
  }

  /**
   * 用握手数据加密任意明文 JSON。
   *
   * @param token 握手令牌
   * @param key 握手派生密钥（Base64URL）
   * @param plaintext 明文 JSON
   * @return 传输密文
   */
  String seal(String token, String key, String plaintext) { // 用握手数据加密明文 JSON。
    return AesGcm.sealText(Base64.getUrlDecoder().decode(key),plaintext,token);
  }

  @BeforeEach void setup() { user=account(id()); }

  @Test void handshakeReturnsEphemeralTokenAndDerivedKeyWithoutCaching() throws Exception { // 握手返回派生密钥、算法与有效期，且禁止缓存。
    var response=call(new Client(),"GET",HANDSHAKE,null,200).getResponse();
    assertEquals("no-store",response.getHeader("Cache-Control"));
    var data=parse(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    assertEquals("AES-256-GCM",data.path("algorithm").asText());
    assertEquals(600,data.path("ttlSeconds").asInt());
    assertEquals(20,Base64.getUrlDecoder().decode(data.path("token").asText()).length);
    assertEquals(32,Base64.getUrlDecoder().decode(data.path("key").asText()).length);
    assertNotEquals(data.path("token").asText(),data.path("key").asText());
  }

  @Test void encryptedLoginSucceedsWithBoundToken() throws Exception { // 加密登录可建立认证会话并轮换 CSRF。
    var c=new Client();
    csrf(c);
    var handshake=handshake();
    String token=handshake.path("token").asText();
    String sealed=seal(token,handshake.path("key").asText(),obj("email",user+"@example.test","password",PASSWORD).toString());
    call(c,"POST","/api/v1/auth/login",obj("data",sealed).toString(),200,"X-Crypto","AES-256-GCM","X-Crypto-Token",token);
    assertNotNull(c.cookie,"加密登录成功后应下发 AUTH_TOKEN");
    assertTrue(c.cookie.getValue().length()>20);
  }

  @Test void missingCryptoHeaderKeepsPlaintextCompatibilityInLocalProfile() throws Exception { // 本地默认未强制加密，明文登录仍被接受。
    var c=new Client();
    csrf(c);
    call(c,"POST","/api/v1/auth/login",obj("email",user+"@example.test","password",PASSWORD).toString(),200);
    assertNotNull(c.cookie);
  }

  @Test void unknownAlgorithmIsRejected() throws Exception { // 未支持的算法在解密前被拒绝。
    var c=new Client();
    csrf(c);
    var sealed=seal(handshake().path("token").asText(),handshake().path("key").asText(),obj("email",user+"@example.test","password",PASSWORD).toString());
    var body=call(c,"POST","/api/v1/auth/login",obj("data",sealed).toString(),400,"X-Crypto","AES-128-CBC","X-Crypto-Token",handshake().path("token").asText());
    assertTrue(body.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("INVALID_REQUEST"));
  }

  @Test void tamperedOrForeignTokenCiphertextIsRejected() throws Exception { // 令牌与密文不匹配时统一按解密失败拒绝。
    var c=new Client();
    csrf(c);
    String first=handshake().path("token").asText();
    String second=handshake().path("token").asText();
    var envelope=obj("data",seal(first,handshakeKeyFor(first),obj("email",user+"@example.test","password",PASSWORD).toString())).toString();
    var response=call(c,"POST","/api/v1/auth/login",envelope,400,"X-Crypto","AES-256-GCM","X-Crypto-Token",second);
    assertTrue(response.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("请求体解密失败"));
  }

  @Test void expiredTokenIsRejected() throws Exception { // 过期握手令牌被拒绝且提示重新握手。
    var c=new Client();
    csrf(c);
    String expired=expiredToken();
    String key=transport.handshakeKey(expired);
    var envelope=obj("data",seal(expired,key,obj("email",user+"@example.test","password",PASSWORD).toString())).toString();
    var response=call(c,"POST","/api/v1/auth/login",envelope,400,"X-Crypto","AES-256-GCM","X-Crypto-Token",expired);
    assertTrue(response.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("过期"));
  }

  @Test void oversizedEncryptedBodyIsRejectedWith413() throws Exception { // 解密入口在读取超过 2MB 时返回 413，避免内存放大攻击。
    var c=new Client();
    csrf(c);
    String token=handshake().path("token").asText();
    String padded=obj("padding","x".repeat(2*1024*1024)).toString();
    var envelope=obj("data",seal(token,handshakeKeyFor(token),padded)).toString();
    var response=call(c,"POST","/api/v1/auth/login",envelope,413,"X-Crypto","AES-256-GCM","X-Crypto-Token",token);
    assertTrue(response.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("PAYLOAD_TOO_LARGE"));
  }

  @Test void securityHeadersAreAppliedToApiResponses() throws Exception { // API 响应带安全头；非 HTTPS 请求不下发 HSTS。
    var response=call(new Client(),"GET","/api/v1/session/csrf",null,200).getResponse();
    assertEquals("nosniff",response.getHeader("X-Content-Type-Options"));
    assertEquals("DENY",response.getHeader("X-Frame-Options"));
    assertEquals("no-referrer",response.getHeader("Referrer-Policy"));
    assertNotNull(response.getHeader("Content-Security-Policy"));
    assertNull(response.getHeader("Strict-Transport-Security"));
  }

  private String handshakeKeyFor(String token) { // 通过组件与一次握手结果核对密钥一致，避免测试自造密钥。
    return transport.handshakeKey(token);
  }

  private static String expiredToken() { // 构造已过期的握手令牌。
    byte[] payload=new byte[20];
    System.arraycopy(AesGcm.randomBytes(16),0,payload,0,16);
    long expiresAt=Instant.now().getEpochSecond()-60;
    payload[16]=(byte)(expiresAt>>>24);payload[17]=(byte)(expiresAt>>>16);payload[18]=(byte)(expiresAt>>>8);payload[19]=(byte)expiresAt;
    return Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
  }
}