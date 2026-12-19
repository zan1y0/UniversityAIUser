/**
 * 文件说明：STOMP 入站拦截器：建立 Principal、校验 CSRF、限制可发送与可订阅的目的地。
 */
package com.kaoyan.ai.infrastructure.realtime;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import jakarta.servlet.http.HttpSession;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 入站校验
 * STOMP 入站拦截器：建立 Principal、校验 CSRF、限制可发送与可订阅的目的地。
 * <p>白名单之外一律拒绝：SEND 只能到 {@code /app/chat.send} 与 {@code /app/chat.ready}；
 * SUBSCRIBE 只能是本人的 {@code /user/queue/*} 四个队列，因此无法订阅 /topic、/queue 或他人队列，
 * 也无法直接向 Broker 队列发送。CONNECT 帧必须带与 HTTP 会话一致的 X-CSRF-Token，阻断跨站连接。</p>
 */
@Component
public class ChatInboundInterceptor implements ChannelInterceptor {
  private static final Logger log = LoggerFactory.getLogger(ChatInboundInterceptor.class);

  /** 允许发送的应用目的地。 */
  public static final String SEND = "/app/chat.send";
  /** 客户端完成订阅后发送的“就绪”信号，用于下发在线快照并触发补拉。 */
  public static final String READY = "/app/chat.ready";
  /** 允许订阅的个人队列：必须是当前用户的 /user/queue/*，直接订阅 /queue、/topic 一律拒绝。 */
  public static final Set<String> QUEUES = Set.of("/user" + ChatRealtimeGateway.MESSAGES,
      "/user" + ChatRealtimeGateway.ACKS, "/user" + ChatRealtimeGateway.EVENTS,
      "/user" + ChatRealtimeGateway.PRESENCE);

  /** 允许使用站内消息的角色。 */
  private static final Set<String> CHAT_ROLES = Set.of("STUDENT", "TEACHER");

  private final ChatSessions sessions;
  private final ChatPresence presence;
  private final JwtService jwt;
  private final PermissionService permissions;

  /**
   * @param sessions 连接注册表
   * @param presence 在线状态
   * @param jwt 令牌校验
   * @param permissions 账号、认证版本与角色复核
   */
  // 步骤 1：保存连接表、在线状态、令牌与权限服务，下面每一步校验都要用到。
  public ChatInboundInterceptor(ChatSessions sessions, ChatPresence presence, JwtService jwt,
      PermissionService permissions) { // 初始化ChatInboundInterceptor，保存依赖或初始数据。
    this.sessions = sessions;
    this.presence = presence;
    this.jwt = jwt;
    this.permissions = permissions;
  }

  @Override
  // 步骤 2：所有入站帧都从这儿过一遍，按帧类型分发到各自的处理逻辑。
  public Message<?> preSend(Message<?> message, MessageChannel channel) { // 拦截 STOMP 入站帧，校验连接身份、CSRF 及允许的消息目的地。
    var accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (accessor == null || accessor.getCommand() == null) return message;

    // 步骤 3：CONNECT 建身份、SEND/SUBSCRIBE 先鉴权、DISCONNECT 做清理；其它帧（比如心跳）不拦。
    switch (accessor.getCommand()) {
      case CONNECT, STOMP -> connect(accessor);
      case SEND -> send(accessor);
      case SUBSCRIBE -> subscribe(accessor);
      case DISCONNECT -> disconnect(accessor);
      default -> { }
    }
    // 步骤 4：兜底——除断开帧外都必须有 Principal，否则 /user 目的地和业务层都拿不到身份。
    // 兜底：SUBSCRIBE 与 SEND 必须携带 Principal，否则 /user 目的地与业务层都拿不到身份。
    if (!accessor.getCommand().equals(StompCommand.DISCONNECT) && accessor.getUser() == null) {
      var connection = sessions.get(accessor.getSessionId());
      if (connection != null) accessor.setUser(connection.authentication());
    }
    return message;
  }

  /**
   * CONNECT：核对 CSRF、重新验签、确认角色，然后登记连接并建立 Principal。
   *
   * @param accessor 当前帧头
   */
  // 步骤 5：CONNECT 复核：从握手属性里取身份快照、CSRF 和连接 ID；缺了就说明没走过握手，直接拒绝。
  private void connect(StompHeaderAccessor accessor) { // CONNECT：核对 CSRF、重新验签、确认角色，然后登记连接并建立 Principal。
    Map<String, Object> attributes = accessor.getSessionAttributes();
    if (attributes == null) throw new MessagingException("缺少握手会话属性");
    String user = (String) attributes.get(ChatHandshakeInterceptor.USER);
    String role = (String) attributes.get(ChatHandshakeInterceptor.ROLE);
    Object version = attributes.get(ChatHandshakeInterceptor.VERSION);
    String token = (String) attributes.get(ChatHandshakeInterceptor.TOKEN);
    String expected = (String) attributes.get(ChatHandshakeInterceptor.CSRF);
    String connectionId = (String) attributes.get(ChatHandshakeInterceptor.CONNECTION);
    if (user == null || connectionId == null) throw new MessagingException("连接未通过握手认证");
    HttpSession httpSession = (HttpSession) attributes.get(ChatHandshakeInterceptor.SESSION);
    String mode = (String) attributes.get(ChatHandshakeInterceptor.AUTH_MODE);
    String provided = accessor.getFirstNativeHeader("X-CSRF-Token");
    if (provided == null) provided = accessor.getFirstNativeHeader("x-csrf-token");
    // 浏览器 Cookie 连接必须带与 HTTP 会话一致的 CSRF 令牌，且以会话里的实时令牌为准（登录会轮换令牌）；
    // 纯 Bearer 客户端不依赖环境凭证，没有跨站伪造面，因此不强制 CSRF。
    // 步骤 6：浏览器 Cookie 连接必须带和 HTTP 会话一致的 X-CSRF-Token，并以会话里的实时值为准（登录会轮换令牌）；纯 Bearer 客户端没有跨站伪造面，不强制。
    if (!"bearer".equals(mode)) {
      if (httpSession == null)
        throw new MessagingException("缺少浏览器会话，请先获取 CSRF 令牌再连接");
      try {
        expected = ChatHandshakeInterceptor.csrfToken(httpSession);
      } catch (IllegalStateException invalidated) {
        throw new MessagingException("登录会话已失效，请重新登录");
      }
      if (expected == null || provided == null || !expected.equals(provided))
        throw new MessagingException("CSRF 校验失败，请重新获取令牌后再连接");
    }
    // 步骤 7：再用令牌验一次签名，并让权限服务复核一次：握手到 CONNECT 之间可能已经退出登录、被撤销或过期。
    long expiresAt = Long.MAX_VALUE;
    try {
      if (token != null) {
        var verified = jwt.verify(token);
        user = verified.getSubject();
        role = verified.getClaimAsString("activeRole");
        version = verified.getClaims().get("authVersion");
        expiresAt = verified.getExpiresAt() == null ? Long.MAX_VALUE : verified.getExpiresAt().toEpochMilli();
      }
      if (!"STUDENT".equals(role) && !"TEACHER".equals(role)) throw new MessagingException("当前角色不能使用站内消息");
      permissions.validate(user, role, version);
    } catch (MessagingException error) {
      throw error;
    } catch (RuntimeException error) {
      log.debug("CONNECT 复核失败：{}", error.getMessage());
      throw new MessagingException("登录已失效，请重新登录");
    }
    // 步骤 8：建 Principal，名字就是 userId、权限是 ROLE_角色；之后 /user 目的地的消息就靠它投到本人队列。
    Principal principal = new UsernamePasswordAuthenticationToken(user, null,
        List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    accessor.setUser(principal);

    // 步骤 9：登记这条连接（连同令牌和到期时间，供后面的持续复核）并写入在线状态；同一账号多设备各占一条。
    sessions.add(new ChatSessions.Connection(accessor.getSessionId(), user, role, version, connectionId,
        (org.springframework.security.core.Authentication) principal, token, expiresAt, Instant.now(), httpSession));
    presence.join(user, connectionId);
  }

  /**
   * SEND：只允许应用目的地，且必须已经建立连接。
   *
   * @param accessor 当前帧头
   */
  // 步骤 10：SEND 先确认连接已认证且此刻仍然有效，再限制只能发往 /app/chat.send 和 /app/chat.ready。
  private void send(StompHeaderAccessor accessor) { // SEND：只允许应用目的地，且必须已经建立连接。
    require(accessor);
    String destination = accessor.getDestination();
    if (!SEND.equals(destination) && !READY.equals(destination))
      throw new MessagingException("不允许向该目的地发送");
  }

  /**
   * SUBSCRIBE：只允许本人的 /user/queue 白名单，禁止订阅他人队列、内部目的地或 Broker 队列。
   *
   * @param accessor 当前帧头
   */
  // 步骤 11：SUBSCRIBE 只许订阅本人的四个 /user/queue/*；/topic、/queue 和别人的队列一律拒绝。
  private void subscribe(StompHeaderAccessor accessor) { // SUBSCRIBE：只允许本人的 /user/queue 白名单，禁止订阅他人队列、内部目的地或 Broker 队列。
    require(accessor);
    String destination = accessor.getDestination();
    if (destination == null || !QUEUES.contains(destination))
      throw new MessagingException("不允许订阅该目的地");
  }

  /**
   * DISCONNECT：立即清理连接与在线状态，异常断线由传输层回调兜底。
   *
   * @param accessor 当前帧头
   */
  // 步骤 12：DISCONNECT 立刻清掉登记和在线状态；网络异常导致的断线由传输层回调兜底。
  private void disconnect(StompHeaderAccessor accessor) { // DISCONNECT：立即清理连接与在线状态，异常断线由传输层回调兜底。
    var connection = sessions.remove(accessor.getSessionId());
    if (connection != null) presence.leave(connection.userId(), connection.connectionId());
  }

  // 步骤 13：每次受保护操作前重新取连接并复核；一发现失效就立即关连接，不等定时复核。
  private ChatSessions.Connection require(StompHeaderAccessor accessor) { // 校验入站请求条件，不满足时拒绝操作。
    String sessionId = accessor.getSessionId();
    var connection = sessions.get(sessionId);
    if (connection == null) throw new MessagingException("连接未认证");
    try {
      revalidate(connection);
    } catch (ApiException error) {
      // 受保护操作执行前就发现失效：立即关闭这条连接，而不是等定时复核兜底。
      closeInvalid(connection, error.status() == 403 ? 4403 : 4401, error.getMessage());
      throw new MessagingException(error.getMessage());
    }
    return connection;
  }

  /**
   * 受保护操作执行前的实时复核：令牌签名与到期、数据库令牌会话撤销、账号状态、activeRole、
   * authVersion 以及浏览器兼容会话是否仍然有效。任一项失效都拒绝本次操作并关闭连接。
   *
   * @param connection 当前连接
   */
  // 步骤 14：先看令牌是否过期、浏览器会话是否还活着（会话被退出登录或超时后，读写会抛异常）。
  private void revalidate(ChatSessions.Connection connection) { // 受保护操作执行前的实时复核：令牌签名与到期、数据库令牌会话撤销、账号状态、activeRole、 authVersion 以及浏览器兼容会话是否仍然有效。
    if (connection.expired(System.currentTimeMillis()))
      throw new ApiException(401, "UNAUTHENTICATED", "登录已过期，请重新连接");
    if (!connection.sessionAlive())
      throw new ApiException(401, "UNAUTHENTICATED", "登录会话已失效，请重新登录");
    try {
      // 步骤 15：再验令牌签名、主体是否一致、角色和 authVersion；任何一项失败都拒绝这次操作。
      if (connection.token() != null) {
        var verified = jwt.verify(connection.token());
        if (!connection.userId().equals(verified.getSubject()))
          throw new ApiException(401, "UNAUTHENTICATED", "令牌身份不匹配，请重新登录");
      }
      permissions.validate(connection.userId(), connection.role(), connection.authVersion());
      if (!CHAT_ROLES.contains(connection.role()))
        throw new ApiException(403, "ROLE_NOT_ASSIGNED", "当前角色不能使用站内消息");
    } catch (ApiException error) {
      throw error;
    } catch (RuntimeException error) {
      throw new ApiException(401, "UNAUTHENTICATED", "登录已失效，请重新登录");
    }
  }

  /**
   * 关闭并清理一条已失效连接。
   *
   * @param connection 失效连接
   * @param code 关闭码：4401 认证失效、4403 权限不足
   * @param reason 关闭原因
   */
  // 步骤 16：关掉底层连接并清理登记与在线状态，避免失效身份继续收到推送。
  private void closeInvalid(ChatSessions.Connection connection, int code, String reason) { // 关闭并清理一条已失效连接。
    sessions.close(connection.sessionId(), new CloseStatus(code, reason));
    if (sessions.remove(connection.sessionId()) != null)
      presence.leave(connection.userId(), connection.connectionId());
  }
}
