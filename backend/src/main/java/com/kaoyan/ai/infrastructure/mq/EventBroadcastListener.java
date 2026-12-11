/**
 * 文件说明：跨实例广播消费者，收到广播后触发本实例相关用户的任务事件或站内消息 SSE 推送。
 */
package com.kaoyan.ai.infrastructure.mq;

import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.messaging.MessagingEvents;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 事件广播消费者：任意实例写入 outbox 后，本实例立刻把该用户的待推送事件发给自己的 SSE 连接。
 *
 * <p>此前事件只能靠本进程 1 秒轮询推送，多实例部署时用户连在 A 实例上、任务在 B 实例执行，
 * 事件就推不到；广播消费者补上了这条路。
 *
 * 跨实例广播消费者，收到广播后触发本实例相关用户的任务事件或站内消息 SSE 推送。
 * <p>主要协作依赖：{@code EventService events}；{@code com.kaoyan.ai.service.messaging.MessagingEvents messages}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class EventBroadcastListener {

  private final EventService events;
  private final com.kaoyan.ai.service.messaging.MessagingEvents messages;

  /**
   * 创建EventBroadcastListener实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param events 持久化事件发布和 SSE 推送服务
   * @param messages 站内消息业务服务
   */
  public EventBroadcastListener(EventService events, com.kaoyan.ai.service.messaging.MessagingEvents messages) {
    this.events = events;
    this.messages = messages;
  }

  /**
   * 收到跨实例事件广播后，触发本实例对应用户的 SSE 或站内消息刷新。
   *
   * @param message 对外或日志使用的错误说明
   */
  @RabbitListener(queues = "#{mqEventQueue.name}")
  public void onEventBroadcast(EventBroadcast message) {
    if ("*".equals(message.userId())) messages.deliver();
    else events.deliverToUser(message.userId());
  }
}