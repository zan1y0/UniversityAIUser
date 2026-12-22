/**
 * 文件说明：群聊消息跨实例广播消费者，把其它实例发布的群消息推送给本实例在线成员。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway;
import com.kaoyan.ai.model.event.dto.GroupMessageBroadcast;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 群聊消息广播消费者。
 * <p>每个实例拥有一个独立匿名队列，绑定到事件 topic 交换机的群聊路由键；消息不会被其它实例抢走，
 * 因此所有存活实例都能收到一份并只推给自己的本地 WebSocket 连接。来源实例忽略自己的回环副本。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class GroupChatBroadcastListener {
  private final ChatRealtimeGateway chat;

  public GroupChatBroadcastListener(ChatRealtimeGateway chat) {
    this.chat = chat;
  }

  /**
   * 收到跨实例群聊广播后推送给本机群成员。
   *
   * @param message 跨实例群聊广播
   */
  @RabbitListener(queues = "#{mqGroupChatQueue.name}")
  public void onGroupMessage(GroupMessageBroadcast message) {
    chat.deliverGroupMessage(message);
  }
}