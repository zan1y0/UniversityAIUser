/**
 * 文件说明：已登记连接的持续复核与在线续期。
 */
package com.kaoyan.ai.infrastructure.realtime;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 兜底同步
 * 已登记连接的持续复核与在线续期。
 * <p>连接一旦建立就会持续推送，因此不能只在 CONNECT 时认证一次：令牌过期、退出登录、令牌撤销、
 * 角色被移除都必须在推送期间被发现，并及时关闭失效连接，避免失效身份继续收到消息。</p>
 * <p>在线状态按连接续期，续期失败（Redis 不可用）由 {@link ChatPresence} 内部降级，不影响推送。</p>
 */
@Component
public class ChatRealtimeScheduler {
  private static final Logger log = LoggerFactory.getLogger(ChatRealtimeScheduler.class);
  private static final Set<String> CHAT_ROLES = Set.of("STUDENT", "TEACHER");

  private final ChatSessions sessions;
  private final ChatPresence presence;
  private final JwtService jwt;
  private final PermissionService permissions;

  /**
   * @param sessions 已认证连接表
   * @param presence Redis 在线状态
   * @param jwt 令牌服务，用于复核撤销
   * @param permissions 权限服务，用于复核角色与认证版本
   */
  // 步骤 1：保存连接表、在线状态、令牌与权限服务。
  public ChatRealtimeScheduler(ChatSessions sessions, ChatPresence presence, JwtService jwt,
      PermissionService permissions) { // 初始化ChatRealtimeScheduler，保存依赖或初始数据。
    this.sessions = sessions;
    this.presence = presence;
    this.jwt = jwt;
    this.permissions = permissions;
  }

  /** 续期在线状态；连接已断但清理延迟时不会误判离线，因为成员只在断开时移除。 */
  @Scheduled(fixedDelayString = "${app.realtime.presence-refresh-ms:20000}", initialDelayString = "${app.realtime.presence-refresh-ms:20000}")
  // 步骤 2：每 20 秒（app.realtime.presence-refresh-ms）给本机每条连接续一次在线状态，单条存活 90 秒；续期失败会降级到本机内存，不影响推送。
  public void refreshPresence() { // 续期在线状态。
    for (var connection : sessions.all()) presence.refresh(connection.userId(), connection.connectionId());
  }

  /** 复核令牌有效期、令牌撤销与角色权限；任何一项失效都关闭对应连接。 */
  @Scheduled(fixedDelayString = "${app.realtime.revalidate-ms:30000}", initialDelayString = "${app.realtime.revalidate-ms:30000}")
  // 步骤 3：每 30 秒（app.realtime.revalidate-ms）把所有已登记连接再核一遍——连接能一直收推送，就不能只在建立时认证一次。
  public void revalidate() { // 复核令牌有效期、令牌撤销与角色权限。
    long now = System.currentTimeMillis();
    for (var connection : sessions.all()) {
      // 步骤 4：令牌过期就用 4401 关掉，客户端收到后回登录页。
      if (connection.expired(now)) {
        close(connection, 4401, "令牌已过期，请重新登录");
        continue;
      }
      // 兼容会话（浏览器 Cookie 登录但无 JWT）必须复核原 HTTP 会话仍然有效，不能沿用手握快照。
      // 步骤 5：浏览器会话被退出登录或超时后也要关连接，不能沿用手握时的身份快照。
      if (!connection.sessionAlive()) {
        close(connection, 4401, "登录会话已失效，请重新登录");
        continue;
      }
      // 步骤 6：再验令牌签名、账号状态、角色和 authVersion；失效按 4401（认证）或 4403（权限）关闭。
      try {
        if (connection.token() != null) jwt.verify(connection.token());
        permissions.validate(connection.userId(), connection.role(), connection.authVersion());
        if (!CHAT_ROLES.contains(connection.role())) close(connection, 4403, "当前角色不能使用站内消息");
      } catch (ApiException error) {
        close(connection, error.status() == 403 ? 4403 : 4401, error.getMessage());
      } catch (RuntimeException error) {
        log.debug("连接复核失败：session={}，{}", connection.sessionId(), error.getMessage());
        close(connection, 4401, "登录已失效，请重新登录");
      }
    }
  }

  /**
   * 关闭并清理一条连接。
   *
   * @param connection 待关闭的连接
   * @param code 关闭码，4401 表示认证失效、4403 表示权限不足
   * @param reason 关闭原因，会出现在客户端断线原因里
   */
  // 步骤 7：关闭底层连接并清理登记与在线状态。
  private void close(ChatSessions.Connection connection, int code, String reason) { // 关闭并清理一条连接。
    sessions.close(connection.sessionId(), new CloseStatus(code, reason));
    if (sessions.remove(connection.sessionId()) != null)
      presence.leave(connection.userId(), connection.connectionId());
  }
}
