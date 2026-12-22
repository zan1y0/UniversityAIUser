/**
 * 文件说明：群聊消息提交后桥接 RabbitMQ 跨实例广播。
 */
package com.kaoyan.ai.infrastructure.realtime;

import com.kaoyan.ai.infrastructure.messaging.rabbit.MqPublisher;
import com.kaoyan.ai.model.event.dto.GroupMessageBroadcast;
import com.kaoyan.ai.service.messaging.MessagingSignals;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 把已提交的群聊消息发布到 RabbitMQ，供其它实例向各自本地连接推送。
 * <p>与 {@link ChatRealtimeGateway#onGroupMessageSent} 监听同一个领域信号：网关负责本实例即时推送，
 * 本组件负责跨实例广播。MQ 未启用或暂时不可用时发送方法静默跳过，不影响本实例推送和数据库持久化。</p>
 */
@Component
public class GroupChatBroadcaster {
  private final MqPublisher mq;
  private final ChatRealtimeGateway chat;

  public GroupChatBroadcaster(MqPublisher mq, ChatRealtimeGateway chat) {
    this.mq = mq;
    this.chat = chat;
  }

  /**
   * 事务提交后广播群聊消息；回滚时不触发。
   *
   * @param signal 群聊消息领域信号
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onGroupMessage(MessagingSignals.GroupMessageSent signal) {
    mq.broadcastGroupMessage(new GroupMessageBroadcast(
        chat.instanceId(), signal.groupId(), signal.groupName(), signal.message()));
  }
}