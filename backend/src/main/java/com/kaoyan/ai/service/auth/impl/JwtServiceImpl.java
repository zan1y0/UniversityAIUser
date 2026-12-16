/**
 * 文件说明：JWT 与刷新令牌服务，签发和验证访问凭证，维护数据库会话、刷新轮换、空闲超时及撤销。
 */
package com.kaoyan.ai.service.auth.impl;

import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.auth.data.TokenSession;
import com.kaoyan.ai.mapper.auth.AuthTokenMapper;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * JWT 只经 HttpOnly Cookie 交给浏览器；数据库保存 jti，支持立即撤销。
 * JWT 与刷新令牌服务，签发和验证访问凭证，维护数据库会话、刷新轮换、空闲超时及撤销。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code NimbusJwtEncoder encoder}；{@code NimbusJwtDecoder decoder}；{@code AuthTokenMapper tokens}；{@code IdentityMapper accounts}；{@code PermissionService permissions}；{@code SecureRandom random}。</p>
 */
@Service("jwtService")
public class JwtServiceImpl implements JwtService {
  
  
  private static final String ISSUER = "university-ai-user";
  private final NimbusJwtEncoder encoder;
  private final NimbusJwtDecoder decoder;
  private final AuthTokenMapper tokens;
  private final boolean secure;
  private final long ttl;
  private final long refreshTtl;
  private final long idleTimeout;
  private final IdentityMapper accounts;
  private final PermissionService permissions;
  private final SecureRandom random = new SecureRandom();

  /**
   * 创建JwtService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param tokens 令牌会话持久化接口
   * @param accounts 账号查询或持久化依赖
   * @param permissions 角色权限服务或待处理权限集合
   * @param environment Spring 当前运行环境及激活配置
   * @param secret 用于签名或验证的密钥配置
   * @param secure 是否要求 Cookie 只通过安全连接发送
   * @param ttl 缓存或锁的有效时间
   * @param refreshTtl 刷新会话绝对有效期
   * @param idleTimeout 会话允许的最长空闲时间
   */
  public JwtServiceImpl(AuthTokenMapper tokens, IdentityMapper accounts, PermissionService permissions, Environment environment,
      @Value("${app.jwt.secret:}") String secret,
      @Value("${server.servlet.session.cookie.secure:false}") boolean secure,
      @Value("${app.jwt.ttl-seconds:900}") long ttl,
      @Value("${app.jwt.refresh-ttl-seconds:604800}") long refreshTtl,
      @Value("${app.jwt.idle-timeout-seconds:1800}") long idleTimeout) { // 初始化JwtService，保存依赖或初始数据。
    this.tokens = tokens;
    this.secure = secure;
    this.ttl = ttl;
    this.accounts = accounts;
    this.permissions = permissions;
    this.refreshTtl = refreshTtl;
    this.idleTimeout = idleTimeout;
    if (environment.matchesProfiles("prod") && !secure)
      throw new IllegalStateException("生产环境认证 Cookie 必须启用 Secure");
    if (ttl < 60 || ttl > 86400) throw new IllegalStateException("JWT 有效期应为 60～86400 秒");
    if (refreshTtl <= ttl || refreshTtl > 2592000 || idleTimeout < 60 || idleTimeout > refreshTtl)
      throw new IllegalStateException("刷新令牌应长于访问令牌且不超过30天，空闲超时应为60秒至刷新有效期");
    byte[] key;
    if (secret.isBlank()) {
      if (environment.matchesProfiles("prod", "dev", "mysql"))
        throw new IllegalStateException("MySQL/生产环境必须设置 APP_JWT_SECRET（至少32字节的Base64随机密钥）");
      key = new byte[32];
      new SecureRandom().nextBytes(key);
    } else {
      try { key = Base64.getDecoder().decode(secret); }
      catch (IllegalArgumentException e) { throw new IllegalStateException("APP_JWT_SECRET 必须为 Base64", e); }
      if (key.length < 32) throw new IllegalStateException("JWT 密钥不得少于32字节");
    }
    var signingKey = new SecretKeySpec(key, "HmacSHA256");
    encoder = new NimbusJwtEncoder(new ImmutableSecret<>(signingKey));
    decoder = NimbusJwtDecoder.withSecretKey(signingKey).macAlgorithm(MacAlgorithm.HS256).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
  }

  /**
   * 优先读取 Authorization Bearer 请求头，否则读取 AUTH_TOKEN Cookie；请求头格式不合法时拒绝认证。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 请求携带的访问令牌；没有认证头和认证 Cookie 时为空 Optional
   */
  public Optional<String> token(HttpServletRequest request) { // 优先读取 Authorization Bearer 请求头，否则读取 AUTH_TOKEN Cookie。
    String authorization = request.getHeader("Authorization");
    if (authorization != null) {
      if (!authorization.startsWith("Bearer ") || authorization.length() <= 7) throw invalid();
      return Optional.of(authorization.substring(7));
    }
    if (request.getCookies() != null)
      for (Cookie cookie : request.getCookies())
        if (COOKIE.equals(cookie.getName())) return Optional.of(cookie.getValue());
    return Optional.empty();
  }

  /**
   * 验证 JWT 签名、颁发者、受众和时间字段，并检查数据库中的令牌会话仍有效，防止使用已撤销凭证。
   *
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @return 已通过签名、声明、期限和数据库会话有效性检查的 JWT
   */
  public Jwt verify(String token) { // 验证 JWT 签名、颁发者、受众和时间字段，并检查数据库中的令牌会话仍有效，防止使用已撤销凭证。
    try {
      Jwt jwt = decoder.decode(token);
      Instant now = Instant.now();
      if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(now)
          || jwt.getIssuedAt() == null || jwt.getIssuedAt().isAfter(now.plusSeconds(30))
          || jwt.getId() == null || jwt.getSubject() == null
          || !jwt.getAudience().contains("university-ai-web")) throw invalid();
      Integer count = tokens.countActive(jwt.getId(), jwt.getSubject(), Timestamp.from(now), cutoff(now));
      if (count == null || count != 1) throw invalid();
      return jwt;
    } catch (JwtException | IllegalArgumentException e) { throw invalid(); }
  }

  /**
   * 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void issue(String user, HttpServletResponse response) { // 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
     issue(user, "STUDENT", response); }

  /**
   * 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void issue(String user, String role, HttpServletResponse response) { // 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
    issue(user, role, 0, response);
  }

  /**
   * 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void issue(String user, String role, long version, HttpServletResponse response) { // 为用户及当前角色创建访问令牌和随机刷新凭证，保存会话记录并通过 Cookie 交付浏览器。
    Instant now = Instant.now(), expires = now.plusSeconds(ttl);
    String jti = UUID.randomUUID().toString();
    String refresh = newRefresh();
    var row = new TokenSession(jti, user, UUID.randomUUID().toString(), digest(refresh),
        Timestamp.from(now.plusSeconds(refreshTtl)), Timestamp.from(now), role, version);
    tokens.deleteExpired(Timestamp.from(now));
    tokens.deleteExpiredHistory(Timestamp.from(now));
    tokens.insertSession(row, Timestamp.from(expires));
    deliver(row, refresh, expires, now, response);
  }

  /**
   * 依据数据库会话生成包含用户、activeRole、authVersion 和 jti 的 JWT，写入访问与刷新 Cookie。
   *
   * @param row 从数据库或输入读取的记录
   * @param refresh 浏览器持有的随机刷新凭证
   * @param expires 令牌、邀请或记录的到期时刻
   * @param now 本次处理采用的当前时刻
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  private void deliver(TokenSession row, String refresh, Instant expires, Instant now, HttpServletResponse response) { // 依据数据库会话生成包含用户、activeRole、authVersion 和 jti 的 JWT，写入访问与刷新 Cookie。
    JwtClaimsSet claims = JwtClaimsSet.builder().issuer(ISSUER).subject(row.userId())
        .claim("activeRole", row.activeRole()).claim("authVersion", row.authVersion())
        .audience(List.of("university-ai-web")).issuedAt(now).expiresAt(expires).id(row.tokenId()).build();
    String token = encoder.encode(JwtEncoderParameters.from(
        JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims)).getTokenValue();
    response.addHeader("Set-Cookie", cookie(COOKIE, token, Duration.between(now, expires).getSeconds()));
    response.addHeader("Set-Cookie", cookie(REFRESH_COOKIE, refresh,
        Duration.between(now, row.refreshExpiresAt().toInstant()).getSeconds()));
  }

  /**
   * 只由普通认证请求更新；SSE 后台验签不会把空闲会话永久续活。
   * 更新普通认证请求对应会话的最后活跃时间；更新失败视为会话失效，不由后台 SSE 校验续活。
   *
   * @param jwt JWT 与刷新会话管理服务
   */
  public void touch(Jwt jwt) { // 只由普通认证请求更新。
    Instant now = Instant.now();
    if (tokens.touch(jwt.getId(), jwt.getSubject(), Timestamp.from(now), cutoff(now)) != 1) throw invalid();
  }

  /**
   * 校验刷新摘要、账号版本、绝对期限和空闲期限，在事务内轮换访问及刷新凭证并检测旧刷新令牌重用。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  @Transactional(noRollbackFor = ApiException.class)
  public void refresh(HttpServletRequest request, HttpServletResponse response) { // 校验刷新摘要、账号版本、绝对期限和空闲期限，在事务内轮换访问及刷新凭证并检测旧刷新令牌重用。
    String hash = refreshHash(request).orElseThrow(this::invalid);
    TokenSession candidate = tokens.byRefresh(hash);
    if (candidate == null) { rejectReuse(hash); throw invalid(); }
    // 与登录、密码重置使用相同的加锁顺序，避免账号变更和续期相互穿插。
    var account = accounts.lockUser(candidate.userId());
    TokenSession row = tokens.lockRefresh(hash);
    if (row == null) { rejectReuse(hash); throw invalid(); }
    Instant now = Instant.now();
    if (account == null || !account.enabled() || account.authVersion() != row.authVersion()
        || !row.refreshExpiresAt().toInstant().isAfter(now)
        || !row.lastSeenAt().toInstant().isAfter(now.minusSeconds(idleTimeout))) {
      tokens.revokeFamily(row.familyId());
      throw invalid();
    }
    permissions.validate(row.userId(), row.activeRole(), row.authVersion());
    String refresh = newRefresh();
    var next = new TokenSession(UUID.randomUUID().toString(), row.userId(), row.familyId(), digest(refresh),
        row.refreshExpiresAt(), Timestamp.from(now), row.activeRole(), row.authVersion());
    Instant expires = now.plusSeconds(ttl);
    if (expires.isAfter(row.refreshExpiresAt().toInstant())) expires = row.refreshExpiresAt().toInstant();
    tokens.remember(hash, row.familyId(), row.refreshExpiresAt());
    if (tokens.rotate(next, hash, Timestamp.from(expires)) != 1) throw invalid();
    deliver(next, refresh, expires, now, response);
  }

  /**
   * 查询已使用刷新摘要所属会话族，发现重用时撤销整个会话族，阻止旧凭证继续刷新。
   *
   * @param hash 已计算的口令或令牌摘要
   */
  private void rejectReuse(String hash) { // 查询已使用刷新摘要所属会话族，发现重用时撤销整个会话族，阻止旧凭证继续刷新。
    String family = tokens.usedFamily(hash);
    if (family != null) tokens.revokeFamily(family);
  }

  /**
   * 撤销当前请求对应的令牌会话，并清除浏览器上的认证 Cookie。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void revoke(HttpServletRequest request, HttpServletResponse response) { // 撤销当前请求对应的令牌会话，并清除浏览器上的认证 Cookie。
    revokeActive(request);
    clear(response);
  }

  /**
   * 写入过期 Cookie，清除浏览器访问令牌和刷新令牌。
   *
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void clear(HttpServletResponse response) { // 写入过期 Cookie，清除浏览器访问令牌和刷新令牌。
    response.addHeader("Set-Cookie", cookie(COOKIE, "", 0));
    response.addHeader("Set-Cookie", cookie(REFRESH_COOKIE, "", 0));
  }

  /**
   * 根据请求中的刷新或访问凭证撤销当前数据库会话，供退出和重新建立身份使用。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   */
  public void revokeActive(HttpServletRequest request) { // 根据请求中的刷新或访问凭证撤销当前数据库会话，供退出和重新建立身份使用。
    refreshHash(request).ifPresent(hash -> {
      TokenSession row = tokens.byRefresh(hash);
      if (row != null) tokens.revokeFamily(row.familyId());
      else rejectReuse(hash);
    });
    try {
      token(request).ifPresent(value -> {
        Jwt jwt = verify(value);
        tokens.delete(jwt.getId(), jwt.getSubject());
      });
    } catch (ApiException e) { if (e.status() != 401) throw e; }
  }

  /**
   * 按配置构造认证 Cookie，设置路径、有效期及 HttpOnly、Secure、SameSite 等属性。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param value 待校验、转换或保存的值
   * @param age Cookie 有效秒数
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String cookie(String name, String value, long age) { // 按配置构造认证 Cookie，设置路径、有效期及 HttpOnly、Secure、SameSite 等属性。
    return ResponseCookie.from(name, value).path("/api/v1").httpOnly(true)
        .secure(secure).sameSite("Lax").maxAge(Duration.ofSeconds(age)).build().toString();
  }

  /**
   * 读取刷新 Cookie 并计算摘要，数据库比对使用摘要而非浏览器持有的原始刷新凭证。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 刷新 Cookie 的摘要；未携带刷新 Cookie 时为空 Optional
   */
  private Optional<String> refreshHash(HttpServletRequest request) { // 读取刷新 Cookie 并计算摘要，数据库比对使用摘要而非浏览器持有的原始刷新凭证。
    if (request.getCookies() != null)
      for (Cookie cookie : request.getCookies())
        if (REFRESH_COOKIE.equals(cookie.getName()) && cookie.getValue().matches("[A-Za-z0-9_-]{43}"))
          return Optional.of(digest(cookie.getValue()));
    return Optional.empty();
  }

  /**
   * 使用安全随机数生成新的刷新凭证，供会话签发和刷新轮换使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String newRefresh() { // 使用安全随机数生成新的刷新凭证，供会话签发和刷新轮换使用。
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /**
   * 对凭证计算 SHA-256 摘要，避免将刷新凭证原文保存到数据库。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String digest(String value) { // 对凭证计算 SHA-256 摘要，避免将刷新凭证原文保存到数据库。
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.US_ASCII)));
    } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }

  /**
   * 根据当前时间和空闲超时配置计算有效会话的最早活跃时间。
   *
   * @param now 本次处理采用的当前时刻
   * @return 处理得到的 {@code Timestamp} 对象，供调用链后续步骤使用
   */
  private Timestamp cutoff(Instant now) { // 根据当前时间和空闲超时配置计算有效会话的最早活跃时间。
     return Timestamp.from(now.minusSeconds(idleTimeout)); }

  /**
   * 构造登录凭证失效的业务异常，统一认证失败时的状态码和错误信息。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private ApiException invalid() { // 构造登录凭证失效的业务异常，统一认证失败时的状态码和错误信息。
     return new ApiException(401, "UNAUTHENTICATED", "登录已过期或凭证无效，请重新登录"); }
}
