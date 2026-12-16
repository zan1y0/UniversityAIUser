/**
 * 文件说明：JWT 签发/校验的单元测试（JUnit 5 + Mockito）。
 * 数据库会话与账号查询全部打桩；令牌由测试用同一密钥自行签发，不启动 Spring 容器。
 */
package com.kaoyan.ai.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.mapper.auth.AuthTokenMapper;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import com.kaoyan.ai.service.auth.impl.JwtServiceImpl;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@ExtendWith(MockitoExtension.class)
@DisplayName("JwtService 令牌提取、校验与签发（单元测试）")
class JwtServiceUnitTest {

  /** 32 字节固定密钥的 Base64 形式，满足服务端最小长度校验。 */
  private static final String SECRET =
      Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

  private static final String ISSUER = "university-ai-user";
  private static final String AUDIENCE = "university-ai-web";

  @Mock AuthTokenMapper tokens;
  @Mock IdentityMapper accounts;
  @Mock PermissionService permissions;
  @Mock Environment environment;

  private JwtService service;

  @BeforeEach
  void setUp() {
    service = new JwtServiceImpl(tokens, accounts, permissions, environment, SECRET, false,
        900, 604800, 1800);
  }

  /** 用与服务相同的密钥签发令牌，便于验证 verify 的声明与时间校验。 */
  private static String sign(JwtClaimsSet claims) {
    SecretKeySpec key =
        new SecretKeySpec(Base64.getDecoder().decode(SECRET), "HmacSHA256");
    NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    return encoder
        .encode(JwtEncoderParameters.from(
            JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims))
        .getTokenValue();
  }

  private static JwtClaimsSet.Builder claims() {
    Instant now = Instant.now();
    return JwtClaimsSet.builder()
        .issuer(ISSUER)
        .subject("u1")
        .audience(List.of(AUDIENCE))
        .issuedAt(now)
        .expiresAt(now.plusSeconds(300))
        .id("jti-1")
        .claim("activeRole", "STUDENT")
        .claim("authVersion", 1);
  }

  @Test
  @DisplayName("有效令牌且会话仍活跃时校验通过")
  void verify_validToken_ok() {
    given(tokens.countActive(eq("jti-1"), eq("u1"), any(), any())).willReturn(1);

    var jwt = service.verify(sign(claims().build()));

    assertThat(jwt.getId()).isEqualTo("jti-1");
    assertThat(jwt.getSubject()).isEqualTo("u1");
  }

  @Test
  @DisplayName("会话已撤销（活跃数为 0）时返回 401")
  void verify_revokedSession_401() {
    given(tokens.countActive(eq("jti-1"), eq("u1"), any(), any())).willReturn(0);

    assertThatThrownBy(() -> service.verify(sign(claims().build())))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> {
          ApiException api = (ApiException) e;
          assertThat(api.status()).isEqualTo(401);
          assertThat(api.code()).isEqualTo("UNAUTHENTICATED");
        });
  }

  @Test
  @DisplayName("令牌已过期时返回 401")
  void verify_expiredToken_401() {
    Instant past = Instant.now().minusSeconds(3600);
    String token = sign(claims().issuedAt(past.minusSeconds(600)).expiresAt(past).build());

    assertThatThrownBy(() -> service.verify(token))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("登录已过期或凭证无效");
  }

  @Test
  @DisplayName("受众不是本站时返回 401")
  void verify_wrongAudience_401() {
    String token = sign(claims().audience(List.of("someone-else")).build());

    assertThatThrownBy(() -> service.verify(token))
        .isInstanceOf(ApiException.class);
  }

  @Test
  @DisplayName("伪造或损坏的令牌返回 401，不抛底层异常")
  void verify_garbage_401() {
    assertThatThrownBy(() -> service.verify("not-a-jwt"))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> assertThat(((ApiException) e).status()).isEqualTo(401));
  }

  @Test
  @DisplayName("Authorization Bearer 头的令牌优先返回")
  void token_readsBearerHeader() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer abc.def.ghi");

    assertThat(service.token(request)).contains("abc.def.ghi");
  }

  @Test
  @DisplayName("Bearer 后为空时拒绝")
  void token_emptyBearer_401() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer ");

    assertThatThrownBy(() -> service.token(request))
        .isInstanceOf(ApiException.class);
  }

  @Test
  @DisplayName("非 Bearer 认证头时拒绝")
  void token_nonBearerHeader_401() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Basic dXNlcjpwYXNz");

    assertThatThrownBy(() -> service.token(request))
        .isInstanceOf(ApiException.class);
  }

  @Test
  @DisplayName("没有 Authorization 头时回退读取 AUTH_TOKEN Cookie")
  void token_fallbackToCookie() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setCookies(new Cookie("AUTH_TOKEN", "cookie-token"));

    assertThat(service.token(request)).contains("cookie-token");
  }

  @Test
  @DisplayName("没有凭据时返回空 Optional")
  void token_noCredential_empty() {
    assertThat(service.token(new MockHttpServletRequest())).isEmpty();
  }

  @Test
  @DisplayName("签发令牌时写入访问与刷新两个 Cookie")
  void issue_writesTwoCookies() {
    MockHttpServletResponse response = new MockHttpServletResponse();

    service.issue("u1", "STUDENT", response);

    List<String> cookies = response.getHeaders("Set-Cookie");
    assertThat(cookies).hasSize(2);
    assertThat(cookies.toString()).contains("AUTH_TOKEN").contains("REFRESH_TOKEN");
  }

  @Test
  @DisplayName("密钥不足 32 字节时构造失败")
  void constructor_rejectsShortSecret() {
    String shortSecret =
        Base64.getEncoder().encodeToString("short".getBytes());

    assertThatThrownBy(() -> new JwtServiceImpl(tokens, accounts, permissions, environment,
        shortSecret, false, 900, 604800, 1800))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("32");
  }

  @Test
  @DisplayName("访问令牌有效期超出 60~86400 秒时构造失败")
  void constructor_rejectsOutOfRangeTtl() {
    assertThatThrownBy(() -> new JwtServiceImpl(tokens, accounts, permissions, environment,
        SECRET, false, 30, 604800, 1800))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("60");
  }
}