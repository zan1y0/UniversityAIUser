/**
 * 文件说明：已认证聊天连接的注册表。
 */
package com.kaoyan.ai.infrastructure.realtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

/**
 * 已认证聊天连接的注册表。
 * <p>一张表按 STOMP 会话 ID 保存身份快照，另一张保存底层 WebSocketSession，用于服务端在令牌过期、
 * 账号撤销或权限变化时主动断开失效连接。连接 ID 与浏览器端 Cookie 无关，仅用于在线状态的多设备区分。</p>
 */
@Component
public class ChatSessions {

  /**
   * 一条已通过 CONNECT 校验的连接。
   *
   * @param sessionId STOMP 会话 ID，同一个浏览器标签的连接各不相同
   * @param userId 由 Principal 决定的用户 ID，不接受客户端声明
   * @param role 建立连接时的 activeRole
   * @param authVersion 建立连接时的认证版本，账号撤销后不再匹配
   * @param connectionId 在线状态使用的连接标识
   * @param authentication 用于 /user 目的地解析的认证对象，Principal 名即 userId
   * @param token 建立连接时的访问令牌，持续复核时用于发现退出与撤销；兼容会话连接为 null
   * @param expiresAt 令牌到期时刻（毫秒）；兼容会话连接使用 {@link Long#MAX_VALUE}
   * @param connectedAt 建立连接的时刻
   * @param httpSession 浏览器兼容会话；纯 Bearer 连接为 null。受保护操作前用它确认原会话仍然有效，
   *     不能只依赖握手时的身份快照
   */
  // 步骤 1：一条已通过 CONNECT 校验的连接快照：身份、角色、令牌和到期时间都在建立时固定，后续复核拿它对比。
  public record Connection(String sessionId, String userId, String role, Object authVersion,
      String connectionId, Authentication authentication, String token, long expiresAt, Instant connectedAt,
      jakarta.servlet.http.HttpSession httpSession) {

    /** 判断令牌是否已经过期。 */
    // 步骤 2：令牌是否过期；兼容会话（没有 JWT）用 Long.MAX_VALUE，等价于永不过期。
    public boolean expired(long now) { // 判断令牌是否已经过期。
       return expiresAt > 0 && expiresAt <= now; }

    /** 浏览器兼容会话是否仍然有效；纯 Bearer 连接没有会话，视为有效。 */
    // 步骤 3：浏览器会话是否还有效；纯 Bearer 连接没有会话，直接算有效。
    public boolean sessionAlive() { // 浏览器兼容会话是否仍然有效。
       return httpSession == null || alive(httpSession); }
  }

  /**
   * 判断 HTTP 会话是否仍然可用。
   * <p>会话被退出登录、服务重启或超时后，读取属性会抛 {@link IllegalStateException}（Tomcat 也会在
   * 会话失效后拒绝再次读写），这里统一视为已失效，让调用方关闭实时连接。注意不能用
   * {@code userId} 属性判断：JWT Cookie 登录只签发令牌、不写会话身份，会话本身仍然有效。</p>
   *
   * @param session 浏览器会话
   * @return 会话对象仍可读写时为 true
   */
  // 步骤 4：判断 HTTP 会话还能不能用：会话失效后读写会抛 IllegalStateException，这里统一转成 false。
  public static boolean alive(jakarta.servlet.http.HttpSession session) { // 判断 HTTP 会话是否仍然可用。
    if (session == null) return false;
    try {
      session.getAttribute("userId");
      return true;
    } catch (IllegalStateException invalidated) {
      return false;
    }
  }

  /** 单用户连接上限的默认值：同一个账号最多保留 5 条有效连接。 */
  private static final int DEFAULT_MAX_CONNECTIONS = 5;

  /** 连接被“超出上限”淘汰时的关闭状态码；前端收到后停止自动重连，避免多个页面互相挤掉并无限重连。 */
  public static final CloseStatus EVICTED = new CloseStatus(4429, "连接数超过上限，该连接已被淘汰");

  private final Map<String, Connection> connections = new ConcurrentHashMap<>();
  private final Map<String, WebSocketSession> sockets = new ConcurrentHashMap<>();
  private final Map<String, Object> userLocks = new ConcurrentHashMap<>();
  private final List<Consumer<Connection>> detachHooks = new CopyOnWriteArrayList<>();
  private final int maxConnections;

  /**
   * @param maxConnections 单用户最大有效连接数，来自 {@code app.realtime.max-connections}
   */
  // 步骤 5：读取单用户连接上限（app.realtime.max-connections），非法值回退到默认 5。
  public ChatSessions(@Value("${app.realtime.max-connections:5}") int maxConnections) { // 初始化ChatSessions，保存依赖或初始数据。
    this.maxConnections = Math.max(1, maxConnections > 0 ? maxConnections : DEFAULT_MAX_CONNECTIONS);
  }

  /** 单用户最大有效连接数，供测试与诊断断言。 */
  // 步骤 6：对外暴露上限值，测试和诊断断言用。
  public int maxConnections() { // 单用户最大有效连接数，供测试与诊断断言。
     return maxConnections; }

  /**
   * 登记一条已完成认证的连接，并在同一把用户锁内原子执行单实例连接上限。
   * <p>超出上限时按建立时间淘汰最旧连接：先关闭底层 WebSocket，再幂等清理注册表并触发清理回调，
   * 让在线集合只保留真实存活的连接。</p>
   */
  // 步骤 7：登记连接，并在同一把用户锁里执行连接上限：超了按建立时间淘汰最旧的，先关底层 WebSocket 再清理，免得多个页面互相挤。
  public void add(Connection connection) { // 登记一条已完成认证的连接，并在同一把用户锁内原子执行单实例连接上限。
    synchronized (lockOf(connection.userId())) {
      connections.put(connection.sessionId(), connection);
      var owned = connections.values().stream()
          .filter(c -> c.userId().equals(connection.userId()))
          .sorted(java.util.Comparator.comparing(Connection::connectedAt)
              .thenComparing(Connection::sessionId))
          .toList();
      int overflow = owned.size() - maxConnections;
      for (var candidate : owned) {
        if (overflow <= 0) break;
        if (candidate.sessionId().equals(connection.sessionId())) continue;
        close(candidate.sessionId(), EVICTED);
        var removed = remove(candidate.sessionId());
        if (removed != null) notifyDetach(removed);
        overflow--;
      }
    }
  }

  // 步骤 8：每个用户一把锁，保证同一账号的上限判断是原子的。
  private Object lockOf(String userId) { // 获取指定连接的同步锁，协调会话状态变更。
    return userLocks.computeIfAbsent(userId, key -> new Object());
  }

  // 步骤 9：通知所有“连接已移除”回调（目前用于清在线状态）；某个回调抛错不影响其它回调。
  private void notifyDetach(Connection connection) { // 通知连接已移除以更新在线状态。
    for (var hook : detachHooks) {
      try { hook.accept(connection); } catch (RuntimeException ignored) { }
    }
  }

  /** 读取连接身份；未知会话返回 null。 */
  // 步骤 10：按 STOMP 会话 ID 取连接身份，没登记过返回 null。
  public Connection get(String sessionId) { // 读取连接身份。
     return sessionId == null ? null : connections.get(sessionId); }

  /** 绑定底层 WebSocket 会话，供服务端主动关闭。 */
  // 步骤 11：把底层 WebSocket 会话绑上来，服务端才能主动关它。
  public void socket(String sessionId, WebSocketSession socket) { // 绑定底层 WebSocket 会话，供服务端主动关闭。
    if (sessionId != null && socket != null) sockets.put(sessionId, socket);
  }

  /** 移除连接并返回其身份；重复移除返回 null，因此清理是幂等的。 */
  // 步骤 12：移除并返回连接；重复移除返回 null，所以清理逻辑可以放心重入。
  public Connection remove(String sessionId) { // 移除连接并返回其身份。
    if (sessionId == null) return null;
    sockets.remove(sessionId);
    return connections.remove(sessionId);
  }

  /** 当前全部连接。 */
  // 步骤 13：当前所有连接（拷贝一份，遍历时不会被并发修改）。
  public List<Connection> all() { // 当前全部连接。
     return List.copyOf(connections.values()); }

  /** 指定用户当前的连接数量。 */
  // 步骤 14：某个用户当前有几条连接，推送前判断和在线快照都会用到。
  public long count(String userId) { // 指定用户当前的连接数量。
    return connections.values().stream().filter(c -> c.userId().equals(userId)).count();
  }

  /** 指定用户的全部连接。 */
  // 步骤 15：某个用户的全部连接。
  public List<Connection> of(String userId) { // 指定用户的全部连接。
    return connections.values().stream().filter(c -> c.userId().equals(userId)).toList();
  }

  /** 已登记连接数，供健康检查与日志使用。 */
  // 步骤 16：连接总数，健康检查和日志用。
  public int size() { // 已登记连接数，供健康检查与日志使用。
     return connections.size(); }

  /** 注册“连接真正移除”回调，用于清理在线状态而不引入依赖环。 */
  // 步骤 17：注册移除回调，让在线状态清理不必反过来依赖本类。
  public void onDetach(Consumer<Connection> hook) { // 注册“连接真正移除”回调，用于清理在线状态而不引入依赖环。
     detachHooks.add(hook); }

  /**
   * 关闭一条连接；连接已经不可用时忽略异常。
   *
   * @param sessionId STOMP 会话 ID
   * @param status 关闭状态码，认证失效使用 4401，权限变化使用 4403，超出连接上限使用 4429
   */
  // 步骤 18：关闭底层连接；已经关掉或已经不可用的直接忽略，避免清理流程被异常打断。
  public void close(String sessionId, CloseStatus status) { // 关闭一条连接。
    var socket = sockets.remove(sessionId);
    if (socket == null) return;
    try {
      if (socket.isOpen()) socket.close(status);
    } catch (Exception ignored) {
      // 关闭失败说明连接已经不可用。
    }
  }

  /**
   * 移除连接并执行清理回调。
   *
   * @param sessionId STOMP 会话 ID
   */
  // 步骤 19：移除连接并触发回调，供传输层在连接彻底断掉时调用。
  public void detach(String sessionId) { // 移除连接并执行清理回调。
    var connection = remove(sessionId);
    if (connection == null) return;
    notifyDetach(connection);
  }
}
