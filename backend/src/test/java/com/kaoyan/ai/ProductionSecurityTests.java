/**
 * 文件说明：生产 HTTPS 跳转及认证 Cookie 的安全属性的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 生产 HTTPS 跳转及认证 Cookie 的安全属性的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code MockMvc mvc}；{@code com.kaoyan.ai.service.auth.JwtService jwt}；{@code com.kaoyan.ai.persistence.mapper.IdentityMapper accounts}。</p>
 */
@SpringBootTest(properties = {
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.url=jdbc:h2:mem:production_security;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.flyway.locations=classpath:db/migration/h2,classpath:com/kaoyan/ai/persistence/migration",
    "app.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
    "app.account-mail.public-url=https://example.test",
    "app.account-mail.code-secret=production-test-only-code-secret-32-bytes",
    "app.cors.allowed-origins=https://example.test", "app.seed-local=false"
})
@ActiveProfiles("prod")
@AutoConfigureMockMvc
class ProductionSecurityTests {
  @Autowired MockMvc mvc;
  @Autowired com.kaoyan.ai.service.auth.JwtService jwt;
  @Autowired com.kaoyan.ai.persistence.mapper.IdentityMapper accounts;

  /**
   * 验证生产配置将 HTTP 重定向到安全通道并正常处理 HTTPS 请求。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void redirectsHttpAndServesSecureRequests() throws Exception { // 验证生产配置将 HTTP 重定向到安全通道并正常处理 HTTPS 请求。
    mvc.perform(get("http://example.test/api/v1/session/csrf"))
        .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("https://example.test/api/v1/session/csrf"));
    mvc.perform(get("/api/v1/session/csrf").secure(true)).andExpect(status().isOk());
  }

  /**
   * 验证访问和刷新 Cookie 均包含生产所需安全属性。
   */
  @Test void issuesBothCookiesWithAllProductionAttributes() { // 验证访问和刷新 Cookie 均包含生产所需安全属性。
    String user = java.util.UUID.randomUUID().toString();
    accounts.insertAccount(user, user + "@example.test", "部署测试", "!test", "ENABLED", true, true);
    try {
      var response = new org.springframework.mock.web.MockHttpServletResponse();
      jwt.issue(user, response);
      assertEquals(2, response.getHeaders("Set-Cookie").size());
      for (String cookie : response.getHeaders("Set-Cookie")) {
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("SameSite=Lax"));
        assertTrue(cookie.contains("Max-Age="));
      }
    } finally { accounts.revokeTokens(user); }
  }
}
