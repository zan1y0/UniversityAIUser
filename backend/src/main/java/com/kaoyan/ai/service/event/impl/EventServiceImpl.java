/**
 * 文件说明：后台任务 SSE 事件服务，将事件持久化到 outbox，按游标推送和补发，并持续检查订阅身份有效性。
 */
package com.kaoyan.ai.service.event.impl;

import com.kaoyan.ai.service.event.EventService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.messaging.rabbit.MqPublisher;
import com.kaoyan.ai.repository.event.EventOutboxRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import com.kaoyan.ai.service.auth.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 后台任务 SSE 事件服务，将事件持久化到 outbox，按游标推送和补发，并持续检查订阅身份有效性。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code SessionService sessions}；{@code ContractRegistry contract}；{@code EventOutboxRepository outbox}；{@code JwtService jwt}；{@code PermissionService permissions}；{@code MqPublisher mq}；{@code List<Client> clients}。</p>
 */
@Service("eventService")
public class EventServiceImpl implements EventService {
  private final RecordRepository db;
  private final SessionService sessions;
  private final ContractRegistry contract;
  private final EventOutboxRepository outbox;
  private final JwtService jwt;
  private final PermissionService permissions;
  private final MqPublisher mq;

  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   */
  private static class Client {
    final String user;
    final SseEmitter emitter;
    final jakarta.servlet.http.HttpSession session;
    final String sessionId;
    final String token;
    long cursor;
    long ping;

    /**
     * 创建Client实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
     *
     * @param u 当前参与计算的用户或记录
     * @param e 待处理的异常
     * @param c 领域请求上下文，包含用户及请求参数
     * @param s 待解析或摘要计算的字符串
     * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
     */
    Client(String u, SseEmitter e, long c, jakarta.servlet.http.HttpSession s, String token) { // 初始化Client，保存依赖或初始数据。
      user = u;
      emitter = e;
      cursor = c;
      session = s;
      sessionId = s == null ? null : s.getId();
      this.token = token;
      ping = System.currentTimeMillis();
    }
  }

  private static final int MAX_CLIENTS_PER_USER = 5;

  private final List<Client> clients = new CopyOnWriteArrayList<>();

  /**
   * 创建EventService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param sessions 请求身份和会话辅助服务
   * @param contract OpenAPI 契约注册及校验组件
   * @param outbox 持久化事件仓储
   * @param jwt JWT 与刷新会话管理服务
   * @param permissions 角色权限服务或待处理权限集合
   * @param mq 消息队列发布组件
   */
  public EventServiceImpl(
      RecordRepository db,
      SessionService sessions,
      ContractRegistry contract,
      EventOutboxRepository outbox, JwtService jwt, PermissionService permissions, MqPublisher mq) { // 初始化EventService，保存依赖或初始数据。
    this.db = db;
    this.sessions = sessions;
    this.contract = contract;
    this.outbox = outbox;
    this.jwt = jwt;
    this.permissions = permissions;
    this.mq = mq;
  }

  /**
   * 将用户事件写入数据库 outbox，形成可按游标补发的事件，再通知推送及跨实例广播。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param type 事件或资源类型编码
   * @param resource 异步任务关联的业务资源标识
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param data 当前流程的业务数据
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Transactional
  public String publish(String user, String type, String resource, int version, JsonNode data) { // 将用户事件写入数据库 outbox，形成可按游标补发的事件，再通知推送及跨实例广播。
    String eventId = Long.toString(outbox.reserve(user, type));
    ObjectNode n =
        obj(
            "eventId",
            eventId,
            "type",
            type,
            "resourceId",
            resource,
            "version",
            version,
            "occurredAt",
            now(),
            "data",
            data);
    contract.model("EventPayload", n);
    outbox.complete(Long.parseLong(eventId), user, n);
    // 广播给所有实例：其他实例上的 SSE 连接也能立刻收到（本实例重复收到也没关系，游标会去重）。
    // MQ 关闭或 broker 不可用时这里是无害的空操作，1 秒轮询照旧补推。
    mq.broadcastEvent(user, eventId);
    return eventId;
  }

  /**
   * 唤醒事件推送流程，避免等待下一次安全轮询。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param type 事件或资源类型编码
   * @param resource 异步任务关联的业务资源标识
   * @param title 任务、通知或页面标题
   * @param text 待解析、展示或校验的文本
   * @param eventId 数据库事件序号
   */
  public void notify(
      String user, String type, String resource, String title, String text, String eventId) { // 唤醒事件推送流程，避免等待下一次安全轮询。
    ObjectNode n =
        obj(
            "id",
            id(),
            "eventId",
            eventId,
            "type",
            type,
            "title",
            title,
            "content",
            text,
            "resourceId",
            resource,
            "read",
            false,
            "readAt",
            null,
            "createdAt",
            now(),
            "version",
            1);
    db.create("notifications", n.path("id").asText(), user, n);
  }

  /**
   * 清理同一用户已失效的 SSE 连接，避免页面刷新或网络抖动后的旧连接占用并发名额。
   *
   * @param user 当前用户 ID
   */
  private void pruneStaleClients(String user) { // 通过写入探测注释，立即回收已断开但尚未触发完成回调的连接。
    for (Client c : clients) {
      if (!c.user.equals(user)) continue;
      try {
        synchronized (c) {
          c.emitter.send(SseEmitter.event().comment("probe"));
        }
      } catch (Exception e) {
        clients.remove(c);
      }
    }
  }

  /**
   * 校验身份并建立 SSE 订阅，读取客户端 Last-Event-ID 游标以支持断线后的事件补发。
   * <p>业务拒绝：RATE_LIMITED：事件连接过多；INVALID_REQUEST：Last-Event-ID 不合法。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 已登记的 SSE 长连接，后续由事件服务持续推送或结束
   */
  public SseEmitter subscribe(HttpServletRequest r) { // 校验身份并建立 SSE 订阅，读取客户端 Last-Event-ID 游标以支持断线后的事件补发。
    String user = sessions.user(r);
    pruneStaleClients(user);
    if (clients.stream().filter(x -> x.user.equals(user)).count() >= MAX_CLIENTS_PER_USER)
      throw new ApiException(429, "RATE_LIMITED", "事件连接过多");
    long cursor = 0;
    String raw = r.getHeader("Last-Event-ID");
    if (raw != null) {
      try {
        if (!raw.matches("^[1-9][0-9]{0,19}$")) throw new IllegalArgumentException();
        cursor = Long.parseLong(raw);
      } catch (Exception e) {
        throw new ApiException(400, "INVALID_REQUEST", "Last-Event-ID 不合法");
      }
    } else cursor = outbox.latest(user);
    SseEmitter emitter = new SseEmitter(25 * 60 * 1000L);
    Client c = new Client(user, emitter, cursor, r.getSession(false), jwt.token(r).orElse(null));
    clients.add(c);
    emitter.onCompletion(() -> clients.remove(c));
    emitter.onTimeout(
        () -> {
          clients.remove(c);
          emitter.complete();
        });
    emitter.onError(e -> clients.remove(c));
    try {
      emitter.send(SseEmitter.event().comment("connected"));
    } catch (Exception e) {
      clients.remove(c);
    }
    return emitter;
  }

  /**
   * 定时遍历订阅连接，重新验证身份权限并从 outbox 补推事件。
   * <p>调度触发：{@code fixedDelay = 1000}。</p>
   */
  @Scheduled(fixedDelay = 1000)
  public void deliver() { // 定时遍历订阅连接，重新验证身份权限并从 outbox 补推事件。
    for (Client c : clients) push(c);
  }

  /**
   * 收到 MQ 广播后调用：只推送该用户的连接，让事件不必等下一次 1 秒轮询。
   * 在收到跨实例通知后仅刷新指定用户的连接，降低无关连接扫描开销。
   *
   * @param user 当前用户或记录所属用户的 ID
   */
  public void deliverToUser(String user) { // 收到 MQ 广播后调用：只推送该用户的连接，让事件不必等下一次 1 秒轮询。
    for (Client c : clients) if (c.user.equals(user)) push(c);
  }

  /**
   * 向单个订阅按游标发送持久化事件，并处理断线、失效身份和发送异常。
   * <p>业务拒绝：UNAUTHENTICATED：登录已过期；FORBIDDEN：事件订阅权限已撤销。</p>
   *
   * @param c 领域请求上下文，包含用户及请求参数
   */
  private void push(Client c) { // 向单个订阅按游标发送持久化事件，并处理断线、失效身份和发送异常。
    synchronized (c) {
      if (!clients.contains(c)) return;
      try {
        var rows = outbox.after(c.user, c.cursor);
        boolean heartbeat = System.currentTimeMillis() - c.ping > 15000;
        if (rows.isEmpty() && !heartbeat) return;
        java.util.List<String> granted;
        if (c.token != null) {
          var identity = jwt.verify(c.token);
          granted = permissions.validate(c.user, identity.getClaimAsString("activeRole"),
              identity.getClaims().get("authVersion"));
        } else {
          if (c.session == null || !c.user.equals(c.session.getAttribute("userId"))
              || !c.sessionId.equals(c.session.getId()))
            throw new ApiException(401, "UNAUTHENTICATED", "登录已过期");
          granted = permissions.validate(c.user, (String) c.session.getAttribute("activeRole"),
              c.session.getAttribute("authVersion"));
        }
        if (!granted.contains("student:study:use"))
          throw new ApiException(403, "FORBIDDEN", "事件订阅权限已撤销");
        for (var row : rows) {
          c.emitter.send(
              SseEmitter.event().id(Long.toString(row.id())).name(row.type()).data(row.payload()));
          c.cursor = row.id();
        }
        if (heartbeat) {
          // 注释心跳保持原有连通性；命名事件 heartbeat 让前端能做断流看门狗（EventSource 读不到注释）。
          c.emitter.send(SseEmitter.event().comment("heartbeat"));
          c.emitter.send(SseEmitter.event().name("heartbeat").data("1"));
          c.ping = System.currentTimeMillis();
        }
      } catch (ApiException e) {
        // 主动终止（登录失效/权限撤销）：连接本身还可写，正常完成以通知客户端。
        clients.remove(c);
        try {
          c.emitter.complete();
        } catch (Exception ignored) {
          // 连接已随容器关闭，忽略重复完成。
        }
      } catch (Exception e) {
        // 写失败说明对端连接已断：容器会自行回收，此处再 complete 会触发一次注定失败的错误派发。
        clients.remove(c);
      }
    }
  }
}
