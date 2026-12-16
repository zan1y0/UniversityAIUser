/**
 * 文件说明：RabbitMQ 基础设施配置，声明任务、广播和死信拓扑，并配置消息转换及监听消费行为。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 拓扑声明，仅在 {@code app.mq.enabled=true} 时生效。
 *
 * <pre>
 * job.queued  ──▶ kaoyan.job.exchange ──▶ kaoyan.job.queue ──(消费失败/重试耗尽)──▶ kaoyan.dlx ──▶ kaoyan.job.dlq
 * event.broadcast ──▶ kaoyan.event.exchange ──▶ 匿名独占队列（每个实例一条，实现多实例 SSE 扇出）
 * </pre>
 *
 * <p>任务队列、死信队列与交换机持久化；广播队列为匿名独占队列，断线重建，遗漏事件由数据库 outbox 和轮询补齐。
 *
 * RabbitMQ 基础设施配置，声明任务、广播和死信拓扑，并配置消息转换及监听消费行为。
 * <p>主要协作依赖：{@code MqProperties props}。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class RabbitConfig {

  private final MqProperties props;

  /**
   * 创建RabbitConfig实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param props 消息队列运行配置
   */
  public RabbitConfig(MqProperties props) { // 初始化RabbitConfig，保存依赖或初始数据。
    this.props = props;
  }

  /**
   * 创建 JSON 消息转换器，使任务和事件值对象能在发布者与消费者之间序列化传输。
   *
   * @return 处理得到的 {@code Jackson2JsonMessageConverter} 对象，供调用链后续步骤使用
   */
  @Bean
  public Jackson2JsonMessageConverter mqMessageConverter() { // 创建 JSON 消息转换器，使任务和事件值对象能在发布者与消费者之间序列化传输。
    return new Jackson2JsonMessageConverter();
  }

  /**
   * 声明后台任务交换机，用路由键将任务通知发送到任务队列。
   *
   * @return 处理得到的 {@code DirectExchange} 对象，供调用链后续步骤使用
   */
  @Bean
  public DirectExchange mqJobExchange() { // 声明后台任务交换机，用路由键将任务通知发送到任务队列。
    return new DirectExchange(props.getJobExchange(), true, false);
  }

  /**
   * 声明后台任务队列，并配置死信相关参数。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  @Bean
  public Queue mqJobQueue() { // 声明后台任务队列，并配置死信相关参数。
    return QueueBuilder.durable(props.getJobQueue())
        .deadLetterExchange(props.getDeadLetterExchange())
        .deadLetterRoutingKey(props.getDeadLetterRoutingKey())
        .build();
  }

  /**
   * 将后台任务队列按配置路由键绑定到任务交换机。
   *
   * @param mqJobQueue 已声明的后台任务队列
   * @param mqJobExchange 已声明的后台任务交换机
   * @return 处理得到的 {@code Binding} 对象，供调用链后续步骤使用
   */
  @Bean
  public Binding mqJobBinding(Queue mqJobQueue, DirectExchange mqJobExchange) { // 将后台任务队列按配置路由键绑定到任务交换机。
    return BindingBuilder.bind(mqJobQueue).to(mqJobExchange).with(props.getJobRoutingKey());
  }

  /**
   * 声明失败消息使用的死信交换机。
   *
   * @return 处理得到的 {@code DirectExchange} 对象，供调用链后续步骤使用
   */
  @Bean
  public DirectExchange mqDeadLetterExchange() { // 声明失败消息使用的死信交换机。
    return new DirectExchange(props.getDeadLetterExchange(), true, false);
  }

  /**
   * 声明死信队列，承接重试耗尽等无法继续处理的消息。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  @Bean
  public Queue mqDeadLetterQueue() { // 声明死信队列，承接重试耗尽等无法继续处理的消息。
    return QueueBuilder.durable(props.getDeadLetterQueue()).build();
  }

  /**
   * 将死信队列绑定到死信交换机。
   *
   * @param mqDeadLetterQueue 已声明的死信队列
   * @param mqDeadLetterExchange 已声明的死信交换机
   * @return 处理得到的 {@code Binding} 对象，供调用链后续步骤使用
   */
  @Bean
  public Binding mqDeadLetterBinding(Queue mqDeadLetterQueue, DirectExchange mqDeadLetterExchange) { // 将死信队列绑定到死信交换机。
    return BindingBuilder.bind(mqDeadLetterQueue)
        .to(mqDeadLetterExchange)
        .with(props.getDeadLetterRoutingKey());
  }

  /**
   * 声明跨实例事件广播交换机，使每个实例都能收到刷新通知。
   *
   * @return 处理得到的 {@code TopicExchange} 对象，供调用链后续步骤使用
   */
  @Bean
  public TopicExchange mqEventExchange() { // 声明跨实例事件广播交换机，使每个实例都能收到刷新通知。
    return new TopicExchange(props.getEventExchange(), true, false);
  }

  /**
   * 为本实例声明独立事件队列，避免多个实例竞争消费同一份广播。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  @Bean
  public Queue mqEventQueue() { // 为本实例声明独立事件队列，避免多个实例竞争消费同一份广播。
    return new org.springframework.amqp.core.AnonymousQueue();
  }

  /**
   * 将本实例事件队列绑定到广播交换机。
   *
   * @param mqEventQueue 本实例独立事件队列
   * @param mqEventExchange 已声明的广播交换机
   * @return 处理得到的 {@code Binding} 对象，供调用链后续步骤使用
   */
  @Bean
  public Binding mqEventBinding(Queue mqEventQueue, TopicExchange mqEventExchange) { // 将本实例事件队列绑定到广播交换机。
    return BindingBuilder.bind(mqEventQueue).to(mqEventExchange).with(props.getEventRoutingKey());
  }

  /**
   * 装配消息发布模板、转换器及发布确认和退回处理。
   *
   * @param connectionFactory RabbitMQ 连接工厂
   * @param converter JSON 消息转换器
   * @return 处理得到的 {@code RabbitTemplate} 对象，供调用链后续步骤使用
   */
  @Bean
  public RabbitTemplate mqRabbitTemplate(
      ConnectionFactory connectionFactory, Jackson2JsonMessageConverter converter) { // 装配消息发布模板、转换器及发布确认和退回处理。
    RabbitTemplate template = new RabbitTemplate(connectionFactory);
    template.setMessageConverter(converter);
    template.setMandatory(true);
    template.setReturnsCallback(returned -> org.slf4j.LoggerFactory.getLogger(RabbitConfig.class)
        .warn("MQ 消息无法路由：exchange={} routingKey={} code={}，由数据库轮询兜底",
            returned.getExchange(), returned.getRoutingKey(), returned.getReplyCode()));
    return template;
  }
}
