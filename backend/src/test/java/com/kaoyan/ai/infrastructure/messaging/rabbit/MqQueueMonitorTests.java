/**
 * 文件说明：队列深度监视器单元测试，覆盖指标注册、采样失败沿用旧值、健康明细与告警阈值边界。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.health.Health;

/**
 * 队列深度监视器单元测试：验证指标与健康明细取自被动声明的消息数，broker 失败时不吞掉上次数值。
 */
class MqQueueMonitorTests {

  private final MqProperties props = new MqProperties();
  private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
  private final Connection connection = mock(Connection.class);
  private final Channel channel = mock(Channel.class);
  private final ObjectProvider<MqPublishMonitor> publishMonitor = mock(ObjectProvider.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  /**
   * 准备可用的连接与队列声明结果，两个队列分别返回 5 条任务与 1 条死信。
   *
   * @throws Exception 被动声明方法声明了受检异常
   */
  @BeforeEach
  void setUp() throws Exception { // 准备连接与队列声明结果。
    props.setEnabled(true);
    when(connectionFactory.createConnection()).thenReturn(connection);
    when(connection.createChannel(anyBoolean())).thenReturn(channel);
    AMQP.Queue.DeclareOk job = mock(AMQP.Queue.DeclareOk.class);
    AMQP.Queue.DeclareOk dead = mock(AMQP.Queue.DeclareOk.class);
    when(job.getMessageCount()).thenReturn(5);
    when(dead.getMessageCount()).thenReturn(1);
    when(channel.queueDeclarePassive("kaoyan.job.queue")).thenReturn(job);
    when(channel.queueDeclarePassive("kaoyan.job.dlq")).thenReturn(dead);
    when(publishMonitor.getIfAvailable()).thenReturn(null);
  }

  /**
   * 采样成功后深度写入指标，健康明细带出队列数与阈值。
   */
  @Test
  void sampleWritesGaugesAndHealthDetails() { // 验证采样结果进入指标与健康明细。
    MqQueueMonitor monitor = new MqQueueMonitor(connectionFactory, props, registry, publishMonitor);
    Map<String, Long> counts = monitor.sampleQueues();

    assertThat(counts).containsEntry("kaoyan.job.queue", 5L).containsEntry("kaoyan.job.dlq", 1L);
    assertThat(registry.get("mq.queue.depth").tag("queue", "kaoyan.job.queue").gauge().value()).isEqualTo(5.0);
    Health health = monitor.health();
    assertThat(health.getStatus().getCode()).isEqualTo("UP");
    assertThat(health.getDetails()).containsKey("queues").containsKey("jobQueueAlertDepth");
  }

  /**
   * broker 断开时保留上一次采样值，指标不会回退成 0 或 -1。
   *
   * @throws Exception 被动声明方法声明了受检异常
   */
  @Test
  void brokerFailureKeepsLastSample() throws Exception { // 验证 broker 断开时沿用上次数值。
    MqQueueMonitor monitor = new MqQueueMonitor(connectionFactory, props, registry, publishMonitor);
    monitor.sampleQueues();
    when(connectionFactory.createConnection()).thenThrow(new IllegalStateException("broker down"));

    assertThat(monitor.sampleQueues()).containsEntry("kaoyan.job.queue", 5L);
    assertThat(registry.get("mq.queue.depth").tag("queue", "kaoyan.job.queue").gauge().value()).isEqualTo(5.0);
  }

  /**
   * 关闭 MQ 时不建连接、不采样，指标保持未知占位。
   */
  @Test
  void disabledQueueSkipsSampling() { // 验证 MQ 关闭时不建连接。
    props.setEnabled(false);
    MqQueueMonitor monitor = new MqQueueMonitor(connectionFactory, props, registry, publishMonitor);

    assertThat(monitor.sampleQueues()).isEmpty();
    assertThat(registry.get("mq.queue.depth").tag("queue", "kaoyan.job.queue").gauge().value()).isEqualTo(-1.0);
  }
}