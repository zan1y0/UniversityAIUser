/**
 * 文件说明：验证 RabbitMQ 恢复监视器在失败后仍会继续退避探测，并在恢复时只补发一次同步信号。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.ObjectProvider;

/**
 * MqRecoveryWatcher 单元测试。
 *
 * <p>重点回归：检查任务运行期间 {@code pending} 尚未完成，若不清空，失败分支的重新调度会被合并逻辑吞掉，
 * 探测只跑一次，broker 恢复后也永远等不到同步信号。
 */
@SuppressWarnings("unchecked")
class MqRecoveryWatcherTests {

  private MqRecoveryWatcher watcher;

  /** 每个用例后停止探测线程，避免测试之间互相干扰。 */
  @AfterEach
  void tearDown() { // 每个用例后停止探测线程，避免测试之间互相干扰。
    if (watcher != null) watcher.shutdown();
  }

  /** 消费者未就绪时应持续退避重试，恢复后补发一次同步信号。 */
  @Test
  void failedProbeKeepsRetryingUntilConsumersRecover() { // 消费者未就绪时应持续退避重试，恢复后补发一次同步信号。
    AmqpAdmin admin = mock(AmqpAdmin.class);
    when(admin.getQueueInfo("test.queue"))
        .thenThrow(new IllegalStateException("broker down"))
        .thenThrow(new IllegalStateException("broker down"))
        .thenReturn(new QueueInformation("test.queue", 0, 1));
    ChatRealtimeGateway chat = mock(ChatRealtimeGateway.class);

    watcher = watcher(admin, chat, 1000L);
    watcher.check();

    verify(chat, timeout(8000).times(1)).broadcastRecovery();
  }

  /** 连接事件重复触发检查时，同一纪元只补发一次；后续检查不得重复通知。 */
  @Test
  void duplicateChecksInSameEpochBroadcastOnlyOnce() { // 连接事件重复触发检查时，同一纪元只补发一次。
    AmqpAdmin admin = mock(AmqpAdmin.class);
    when(admin.getQueueInfo("test.queue")).thenReturn(new QueueInformation("test.queue", 0, 1));
    ChatRealtimeGateway chat = mock(ChatRealtimeGateway.class);

    watcher = watcher(admin, chat, 500L);
    watcher.check();
    watcher.check();
    watcher.check();

    verify(chat, timeout(3000).times(1)).broadcastRecovery();
    verify(chat, after(800).times(1)).broadcastRecovery();
  }

  /** 构造监视器：连接工厂与监听注册表只做最小桩，避免真正连接 broker。 */
  private MqRecoveryWatcher watcher(AmqpAdmin admin, ChatRealtimeGateway chat, long maxDelay) { // 构造监视器：连接工厂与监听注册表只做最小桩，避免真正连接 broker。
    ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
    Queue queue = mock(Queue.class);
    when(queue.getName()).thenReturn("test.queue");
    RabbitListenerEndpointRegistry registry = mock(RabbitListenerEndpointRegistry.class);
    when(registry.getListenerContainers()).thenReturn(List.of());
    ObjectProvider<AmqpAdmin> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(admin);
    return new MqRecoveryWatcher(connectionFactory, provider, registry, chat, queue, maxDelay);
  }
}
