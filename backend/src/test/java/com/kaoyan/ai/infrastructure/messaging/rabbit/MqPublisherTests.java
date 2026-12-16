/**
 * 文件说明：消息队列开关、任务与广播发布及发送失败降级的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.EventBroadcast;
import com.kaoyan.ai.model.event.dto.JobQueued;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 发布器在不装 RabbitMQ 的机器上必须完全静默：既不能建连接，也不能把异常抛给业务事务。
 *
 * 消息队列开关、任务与广播发布及发送失败降级的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 */
class MqPublisherTests {

  /**
   * 验证关闭时不投递任何消息。
   */
  @Test
  void 关闭时不投递任何消息() { // 验证关闭时不投递任何消息。
    MqProperties props = new MqProperties();
    RabbitTemplate template = mock(RabbitTemplate.class);
    MqPublisher publisher = new MqPublisher(props, providerOf(template));

    publisher.onJobQueued(new JobQueued("u1", "j1"));
    publisher.broadcastEvent("u1", "1");

    verifyNoInteractions(template);
  }

  /**
   * 验证开启时投递任务与广播消息。
   */
  @Test
  void 开启时投递任务与广播消息() { // 验证开启时投递任务与广播消息。
    MqProperties props = new MqProperties();
    props.setEnabled(true);
    RabbitTemplate template = mock(RabbitTemplate.class);
    MqPublisher publisher = new MqPublisher(props, providerOf(template));

    publisher.onJobQueued(new JobQueued("u1", "j1"));
    publisher.broadcastEvent("u1", "9");

    verify(template)
        .convertAndSend(eq("kaoyan.job.exchange"), eq("job.queued"), eq(new JobQueued("u1", "j1")), any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
    verify(template)
        .convertAndSend(
            eq("kaoyan.event.exchange"), eq("event.broadcast"), eq(new EventBroadcast("u1", "9")), any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
  }

  /**
   * 验证broker不可用时只记告警不影响业务。
   */
  @Test
  void broker不可用时只记告警不影响业务() { // 验证broker不可用时只记告警不影响业务。
    MqProperties props = new MqProperties();
    props.setEnabled(true);
    RabbitTemplate template = mock(RabbitTemplate.class);
    doThrow(new IllegalStateException("connection refused"))
        .when(template)
        .convertAndSend(anyString(), anyString(), any(Object.class), any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
    MqPublisher publisher = new MqPublisher(props, providerOf(template));

    publisher.onJobQueued(new JobQueued("u1", "j1"));
    publisher.broadcastEvent("u1", "9");

    verify(template, times(2)).convertAndSend(anyString(), anyString(), any(Object.class), any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
  }

  /**
   * 将测试对象包装为 Spring 依赖提供器，用于模拟可选消息发布模板。
   *
   * @param template 可选 RabbitMQ 消息发送模板
   * @return 处理得到的 {@code ObjectProvider<RabbitTemplate>} 对象，供调用链后续步骤使用
   */
  @SuppressWarnings("unchecked")
  private static ObjectProvider<RabbitTemplate> providerOf(RabbitTemplate template) { // 将测试对象包装为 Spring 依赖提供器，用于模拟可选消息发布模板。
    ObjectProvider<RabbitTemplate> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(template);
    return provider;
  }

  /**
   * 消息体是 record，必须能序列化再反序列化回来，否则真实 broker 上会消费失败。
   * 验证消息可往返序列化。
   */
  @Test
  void 消息可往返序列化() { // 消息体是 record，必须能序列化再反序列化回来，否则真实 broker 上会消费失败。
    Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
    JobQueued job = new JobQueued("u1", "j1");
    EventBroadcast event = new EventBroadcast("u1", "9");

    assertEquals(job, converter.fromMessage(converter.toMessage(job, new MessageProperties())));
    assertEquals(event, converter.fromMessage(converter.toMessage(event, new MessageProperties())));
  }
}
