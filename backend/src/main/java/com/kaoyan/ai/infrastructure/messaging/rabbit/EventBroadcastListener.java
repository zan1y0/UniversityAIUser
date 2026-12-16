/**
 * 文件说明：跨实例广播消费者，收到广播后触发本实例相关用户的任务事件刷新或站内消息同步信号。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.EventBroadcast;

import com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway;
import com.kaoyan.ai.service.event.EventService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 事件广播消费者：任意实例写入 outbox 后，本实例立刻把该用户的待推送事件发给自己的 SSE 连接。
 *
 * <p>此前事件只能靠本进程 1 秒轮询推送，多实例部署时用户连在 A 实例上、任务在 B 实例执行，
 * 事件就推不到；广播消费者补上了这条路。
 *
 * <p>站内消息同样走这条广播：STOMP 简单 Broker 只把消息投给本实例的连接，跨实例的聊天事件
 * 因此改为“广播 → 本实例下发同步信号”，客户端收到信号后按数据库补拉，正文仍以数据库为准。
 *
 * 跨实例广播消费者，收到广播后触发本实例相关用户的任务事件刷新或站内消息同步信号。
 * <p>主要协作依赖：{@code EventService events}；{@code com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway chat}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class EventBroadcastListener {

  private final EventService events;
  private final ChatRealtimeGateway chat;

  /**
   * 创建EventBroadcastListener实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param events 持久化事件发布和 SSE 推送服务
   * @param chat WebSocket 实时推送网关
   */
  public EventBroadcastListener(EventService events, ChatRealtimeGateway chat) { // 初始化EventBroadcastListener，保存依赖或初始数据。
    this.events = events;
    this.chat = chat;
  }

  /**
   * 收到跨实例事件广播后，触发本实例对应用户的事件刷新或站内消息同步信号。
   *
   * @param message 广播消息，userId 为 * 时通知全部在线用户
   */
  @RabbitListener(queues = "#{mqEventQueue.name}")
  public void onEventBroadcast(EventBroadcast message) { // 收到跨实例事件广播后，触发本实例对应用户的事件刷新或站内消息同步信号。
    // 其他任务事件仍走 SSE：先让本实例的 SSE 连接按游标补推，再给站内消息连接发同步信号。
    if ("*".equals(message.userId())) events.deliver();
    else events.deliverToUser(message.userId());
    if ("*".equals(message.userId())) chat.broadcastSync();
    else chat.deliverToUser(message.userId());
  }
}
