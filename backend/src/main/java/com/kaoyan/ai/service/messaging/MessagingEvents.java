/**
 * 文件说明：站内消息 SSE 订阅服务，按当前登录身份推送消息变化，并在连接存续期间重新检查认证和权限。
 */
package com.kaoyan.ai.service.messaging;

import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.service.auth.*;
import jakarta.servlet.http.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 站内消息 SSE 订阅服务，按当前登录身份推送消息变化，并在连接存续期间重新检查认证和权限。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code List<Client> clients}；{@code Map<Client, String> revisions}；{@code MessagingService messages}；{@code JwtService jwt}；{@code PermissionService permissions}；{@code SessionService sessions}。</p>
 */
@Service
public class MessagingEvents {
  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @param session 当前兼容 HTTP 会话
   * @param sessionId 登记订阅时的会话 ID
   * @param emitter 当前 SSE 推送连接
   */
  private record Client(String user, String token, HttpSession session, String sessionId, SseEmitter emitter) {}
  private final List<Client> clients = new CopyOnWriteArrayList<>();
  private final Map<Client, String> revisions = new java.util.concurrent.ConcurrentHashMap<>();
  private final MessagingService messages;
  private final JwtService jwt;
  private final PermissionService permissions;
  private final SessionService sessions;
  /**
   * 创建MessagingEvents实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param messages 站内消息业务服务
   * @param jwt JWT 与刷新会话管理服务
   * @param permissions 角色权限服务或待处理权限集合
   * @param sessions 请求身份和会话辅助服务
   */
  public MessagingEvents(MessagingService messages, JwtService jwt, PermissionService permissions, SessionService sessions) {
    this.messages = messages; this.jwt = jwt; this.permissions = permissions; this.sessions = sessions;
  }
  /**
   * 验证请求身份后创建消息 SSE 连接，登记连接上下文并设置结束、超时和异常清理回调。
   * <p>业务拒绝：RATE_LIMITED：消息连接过多，请关闭部分页面。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 已登记的 SSE 长连接，后续由事件服务持续推送或结束
   */
  public synchronized SseEmitter subscribe(HttpServletRequest request) {
    String user = sessions.user(request);
    if (clients.stream().filter(c -> c.user.equals(user)).count() >= 5)
      throw new ApiException(429, "RATE_LIMITED", "消息连接过多，请关闭部分页面");
    var session = request.getSession(false);
    var emitter = new SseEmitter(25 * 60 * 1000L);
    var client = new Client(user, jwt.token(request).orElse(null), session, session == null ? null : session.getId(), emitter);
    clients.add(client);
    emitter.onCompletion(() -> remove(client));
    emitter.onTimeout(() -> { remove(client); emitter.complete(); });
    emitter.onError(error -> remove(client));
    push(client);
    return emitter;
  }
  /**
   * 移除已结束或发送失败的订阅连接，避免继续向失效客户端推送。
   *
   * @param client 客户端生成的消息幂等标识
   */
  private void remove(Client client) { clients.remove(client); revisions.remove(client); }
  /**
   * 收到业务数据提交事件后触发消息订阅状态检查与推送。
   *
   * @param ignored 仅用于触发刷新或回调的事件，无需读取其正文
   */
  @org.springframework.context.event.EventListener
  public void onChanged(com.kaoyan.ai.infrastructure.cache.BusinessDataChanged ignored) {
    // 订阅推送失败不能影响触发它的业务请求（作答提交等），否则响应会被 SSE 异常污染成 500
    try { deliver(); } catch (RuntimeException ignoredError) { }
  }
  /**
   * 定期检查现有订阅并推送消息变化，持续验证令牌和当前角色权限。
   * <p>调度触发：{@code fixedDelay = 2000}。</p>
   */
  @Scheduled(fixedDelay = 2000)
  public void deliver() {
    for (var client : clients) {
      try { push(client); } catch (RuntimeException error) { remove(client); }
    }
  }
  /**
   * 向单个已认证订阅发送最新消息概览，处理发送失败或身份失效时的连接清理。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   */
  private void push(Client c) {
    try {
      String role;
      Object version;
      if (c.token != null) {
        var identity = jwt.verify(c.token);
        role = identity.getClaimAsString("activeRole"); version = identity.getClaims().get("authVersion");
      } else {
        if (c.session == null || !c.user.equals(c.session.getAttribute("userId")) || !c.sessionId.equals(c.session.getId()))
          throw new IllegalStateException("会话失效");
        role = (String) c.session.getAttribute("activeRole"); version = c.session.getAttribute("authVersion");
      }
      permissions.validate(c.user, role, version);
      if (!Set.of("STUDENT", "TEACHER").contains(role)) throw new IllegalStateException("无消息权限");
      String revision = messages.overview(c.user).path("revision").asText();
      if (!revision.equals(revisions.get(c))) {
        c.emitter.send(SseEmitter.event().name("changed").data("{}"));
        revisions.put(c, revision);
      } else c.emitter.send(SseEmitter.event().comment("heartbeat"));
    } catch (Exception error) {
      remove(c);
      // complete() 在非容器线程调用可能抛 IllegalStateException，这里必须吞掉，
      // 否则异常会顺着事件监听冒泡到业务请求，导致作答接口 500
      try { c.emitter.complete(); } catch (RuntimeException ignoredError) { }
    }
  }
}
