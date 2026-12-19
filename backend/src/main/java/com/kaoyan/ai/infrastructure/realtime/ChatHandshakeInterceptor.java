

/**
 * 文件说明：握手阶段的身份核对。
 */
package com.kaoyan.ai.infrastructure.realtime;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 握手阶段的身份核对。
 * <p>浏览器只持有 HttpOnly 的 AUTH_TOKEN Cookie，因此这里沿用 {@link JwtService#token} 的同一套读取规则：
 * 先 Bearer 头，再 Cookie，最后退回兼容 HttpSession。任意一种方式都要重新验签、核对数据库令牌会话、
 * 账号状态、activeRole 与 authVersion；任一步失败直接拒绝升级，不建立“半认证”连接。</p>
 * <p>握手通过后把身份快照放在 WebSocket 会话属性里，{@link ChatInboundInterceptor} 在 CONNECT 阶段还会再核对一次，
 * 防止握手与 CONNECT 之间发生的撤销或过期。</p>
 */
@Component
public class ChatHandshakeInterceptor implements HandshakeInterceptor {

  
  private static final Logger log = LoggerFactory.getLogger(ChatHandshakeInterceptor.class);

  /** 会话属性：用户 ID。 */
  public static final String USER = "chat.userId";
  /** 会话属性：activeRole。 */
  public static final String ROLE = "chat.role";
  /** 会话属性：authVersion。 */
  public static final String VERSION = "chat.authVersion";
  /** 会话属性：原始访问凭证，CONNECT 与持续推送期间复用校验。 */
  public static final String TOKEN = "chat.token";
  /** 会话属性：CSRF 令牌，供 CONNECT 帧比对。 */
  public static final String CSRF = "chat.csrf";
  /** 会话属性：HttpSession ID，兼容会话连接失效判断。 */
  public static final String HTTP_SESSION = "chat.httpSessionId";
  /** 会话属性：HttpSession 引用；受保护操作前据此确认原会话仍然有效。 */
  public static final String SESSION = "chat.httpSession";
  /** 会话属性：连接 ID，用于多设备在线状态。 */
  public static final String CONNECTION = "chat.connectionId";
  /** 会话属性：握手认证来源：bearer 表示 Authorization 头，session 表示浏览器 Cookie 会话。 */
  public static final String AUTH_MODE = "chat.authMode";

  private final JwtService jwt;
  private final PermissionService permissions;

  /**
   * @param jwt 现有的 JWT 与令牌会话管理服务
   * @param permissions 角色权限服务，负责账号状态、认证版本与角色归属复核
   */
  // 步骤 1：保存令牌服务和权限服务——握手阶段就要验签名、查账号状态和角色，不能只信客户端自称。
  public ChatHandshakeInterceptor(JwtService jwt, PermissionService permissions) { // 初始化ChatHandshakeInterceptor，保存依赖或初始数据。
    this.jwt = jwt;
    this.permissions = permissions;
  }

  // 步骤 2：握手鉴权。浏览器手里只有 HttpOnly 的登录 Cookie，所以这里沿用后端统一的取令牌规则；任何一步失败都不升级协议。
  //握手时校验身份；用户未登录返回 401，角色不是学生或老师返回 403；会话不通过就 return false
  @Override
  public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
      WebSocketHandler handler, Map<String, Object> attributes) { // 在 WebSocket 升级前校验登录身份、角色和认证版本，保存连接认证属性。
    // 步骤 3：只处理 Servlet 请求；拿不到 HTTP 请求就读不到 Cookie，直接 400 拒绝。
    if (!(request instanceof ServletServerHttpRequest servlet)) {
      response.setStatusCode(HttpStatus.BAD_REQUEST);
      return false;
    }
    // 步骤 4：先拿到 HTTP 会话（可能为 null），后面作为“没带令牌”时的兜底登录来源。
    var http = servlet.getServletRequest();
    HttpSession session = http.getSession(false);
    String user = null;
    String role = null;
    Object version = null;
    String token = null;
    try {
      // 步骤 5：按 Bearer 头 → Cookie 的顺序取访问令牌，取到就验签，并读出用户、当前角色和认证版本。
      token = jwt.token(http).orElse(null);
      if (token != null) {
        var verified = jwt.verify(token);
        user = verified.getSubject();
        role = verified.getClaimAsString("activeRole");
        version = verified.getClaims().get("authVersion");
      // 步骤 6：完全取不到令牌时，退回 HttpSession 里的登录信息（兼容老式会话登录）。
      } else if (session != null) {
        user = (String) session.getAttribute("userId");
        if (session.getAttribute("activeRole") instanceof String selected) role = selected;
        version = session.getAttribute("authVersion");
      }
      // 步骤 7：没有身份就是 401；角色不是学生/老师就是 403；再让权限服务核对账号状态与 authVersion（退出登录、换角色都会让它失败）。
      if (user == null) throw new ApiException(401, "UNAUTHENTICATED", "请先登录");
      if (!"STUDENT".equals(role) && !"TEACHER".equals(role))
        throw new ApiException(403, "FORBIDDEN", "当前角色不能使用站内消息");
      permissions.validate(user, role, version);
    // 步骤 8：失败时只写 HTTP 状态码并返回 false：握手到此为止，不会建立半认证连接。
    } catch (ApiException error) {
      log.debug("聊天握手被拒绝：{} {}", error.code(), error.getMessage());
      response.setStatusCode(HttpStatus.valueOf(error.status()));
      return false;
    } catch (RuntimeException error) {
      log.warn("聊天握手失败：{}", error.getMessage());
      response.setStatusCode(HttpStatus.UNAUTHORIZED);
      return false;
    }
    // 步骤 9：通过后把身份快照写进 WebSocket 会话属性；CONNECT 阶段还会再核一次，防止这两步之间令牌被撤销或过期。
    attributes.put(USER, user);
    attributes.put(ROLE, role);
    attributes.put(VERSION, version);
    attributes.put(TOKEN, token);
    attributes.put(CSRF, csrfToken(session));
    attributes.put(HTTP_SESSION, session == null ? null : session.getId());
    attributes.put(SESSION, session);

    // 步骤 10：生成连接 ID，同一账号的多台设备靠它区分在线状态。
    attributes.put(CONNECTION, UUID.randomUUID().toString());

    // 步骤 11：记下这次是 Bearer 头还是浏览器 Cookie 进来的；这两种来源在 CONNECT 阶段对 CSRF 的要求不一样。
    String authorization = http.getHeader("Authorization");
    boolean bearer = authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7);
    attributes.put(AUTH_MODE, bearer ? "bearer" : "session");
    return true;
  }

  /**
   * 读取当前 HTTP 会话里的 CSRF 令牌字符串。
   * <p>SessionCsrfTokenRepository 把 {@link CsrfToken} 对象存在会话属性 {@code csrf} 下，
   * 这里只取其中的令牌值，CONNECT 帧再与客户端提供的 X-CSRF-Token 比对。
   *
   * @param session 当前 HTTP 会话，可能为 null
   * @return 令牌字符串；没有会话或尚未生成令牌时为 null
   */
  // 步骤 12：从会话属性 csrf 里取令牌字符串：Spring 存的是 CsrfToken 对象，这里也兼容直接存字符串。
  static String csrfToken(HttpSession session) { // 读取当前 HTTP 会话里的 CSRF 令牌字符串。
    if (session == null) return null;
    Object value = session.getAttribute("csrf");
    if (value instanceof CsrfToken token) return token.getToken();
    return value instanceof String text ? text : null;
  }

  @Override
  // 步骤 13：握手结束回调，这里不用做事——失败状态码在第 8 步已经写进响应了。
  public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
      WebSocketHandler handler, Exception exception) { // 握手结束回调，无需额外处理；失败状态已在握手前校验中写入。
    // 无需额外处理：失败时已在 beforeHandshake 写入状态码。
  }
}
