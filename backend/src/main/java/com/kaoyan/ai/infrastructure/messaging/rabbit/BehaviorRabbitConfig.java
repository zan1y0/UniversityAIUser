/**
 * 文件说明：行为事件 RabbitMQ 拓扑，声明交换机、落库队列、实时计算队列及死信链路。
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 行为事件拓扑，仅在 {@code app.analytics.rabbit.enabled=true} 时生效。
 *
 * <pre>
 * behavior.event ──▶ kaoyan.behavior.exchange ──┬──▶ kaoyan.behavior.events ──(消费失败/重试耗尽)──▶ kaoyan.behavior.dlq
 *                                               └──▶ kaoyan.behavior.flink
 * </pre>
 *
 * <p>两条队列绑同一个路由键，各拿一份副本：应用侧队列负责落库，实时计算队列交给 Flink，
 * 彼此不争抢消息，对应 Kafka 里两个消费组的语义。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "app.analytics.rabbit", name = "enabled", havingValue = "true")
public class BehaviorRabbitConfig {

  private final BehaviorRabbitProperties props;

  /**
   * 创建行为事件拓扑配置。
   *
   * @param props 行为事件队列配置
   */
  public BehaviorRabbitConfig(BehaviorRabbitProperties props) { // 初始化BehaviorRabbitConfig，保存依赖或初始数据。
    this.props = props;
  }

  /**
   * 声明行为事件交换机。
   *
   * @return 持久化的 topic 交换机
   */
  @Bean
  public TopicExchange behaviorExchange() { // 声明行为事件交换机。
    return new TopicExchange(props.getExchange(), true, false);
  }

  /**
   * 声明应用侧落库队列，并挂上死信参数。
   *
   * @return 落库队列
   */
  @Bean
  public Queue behaviorEventQueue() { // 声明应用侧落库队列，并挂上死信参数。
    return QueueBuilder.durable(props.getEventQueue())
        .deadLetterExchange(props.getDeadLetterExchange())
        .deadLetterRoutingKey(props.getDeadLetterRoutingKey())
        .build();
  }

  /**
   * 声明实时计算队列，同样挂死信参数，避免 Flink 停机时消息无限堆积。
   *
   * @return 实时计算队列
   */
  @Bean
  public Queue behaviorFlinkQueue() { // 声明实时计算队列，同样挂死信参数，避免 Flink 停机时消息无限堆积。
    return QueueBuilder.durable(props.getFlinkQueue())
        .deadLetterExchange(props.getDeadLetterExchange())
        .deadLetterRoutingKey(props.getDeadLetterRoutingKey())
        .build();
  }

  /**
   * 把落库队列绑定到行为事件交换机。
   *
   * @param behaviorEventQueue 落库队列
   * @param behaviorExchange 行为事件交换机
   * @return 绑定关系
   */
  @Bean
  public Binding behaviorEventBinding(Queue behaviorEventQueue, TopicExchange behaviorExchange) { // 把落库队列绑定到行为事件交换机。
    return BindingBuilder.bind(behaviorEventQueue).to(behaviorExchange).with(props.getRoutingKey());
  }

  /**
   * 把实时计算队列绑定到行为事件交换机。
   *
   * @param behaviorFlinkQueue 实时计算队列
   * @param behaviorExchange 行为事件交换机
   * @return 绑定关系
   */
  @Bean
  public Binding behaviorFlinkBinding(Queue behaviorFlinkQueue, TopicExchange behaviorExchange) { // 把实时计算队列绑定到行为事件交换机。
    return BindingBuilder.bind(behaviorFlinkQueue).to(behaviorExchange).with(props.getRoutingKey());
  }

  /**
   * 声明行为事件死信交换机。
   *
   * @return 死信交换机
   */
  @Bean
  public DirectExchange behaviorDeadLetterExchange() { // 声明行为事件死信交换机。
    return new DirectExchange(props.getDeadLetterExchange(), true, false);
  }

  /**
   * 声明行为事件死信队列。
   *
   * @return 死信队列
   */
  @Bean
  public Queue behaviorDeadLetterQueue() { // 声明行为事件死信队列。
    return QueueBuilder.durable(props.getDeadLetterQueue()).build();
  }

  /**
   * 把死信队列绑定到死信交换机。
   *
   * @param behaviorDeadLetterQueue 死信队列
   * @param behaviorDeadLetterExchange 死信交换机
   * @return 绑定关系
   */
  @Bean
  public Binding behaviorDeadLetterBinding(
      Queue behaviorDeadLetterQueue, DirectExchange behaviorDeadLetterExchange) { // 把死信队列绑定到死信交换机。
    return BindingBuilder.bind(behaviorDeadLetterQueue)
        .to(behaviorDeadLetterExchange)
        .with(props.getDeadLetterRoutingKey());
  }

  /**
   * 行为事件专用发送模板。
   *
   * <p>刻意使用默认的简单消息转换器：事件本身已是 JSON 字符串，直接按字节投递，
   * 消费端拿到原样字符串，避免 JSON 转换器把报文还原成 Map 后类型丢失。</p>
   *
   * @param connectionFactory RabbitMQ 连接工厂
   * @return 发送模板
   */
  @Bean
  public RabbitTemplate behaviorRabbitTemplate(ConnectionFactory connectionFactory) { // 行为事件专用发送模板。
    RabbitTemplate template = new RabbitTemplate(connectionFactory);
    template.setMandatory(true);
    template.setReturnsCallback(returned -> org.slf4j.LoggerFactory
        .getLogger(BehaviorRabbitConfig.class)
        .warn("行为事件无法路由：exchange={} routingKey={} code={}",
            returned.getExchange(), returned.getRoutingKey(), returned.getReplyCode()));
    return template;
  }
}
