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
 *交换机/队列/死信/广播匿名队列如何声明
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
   *交换机/队列/死信/广播匿名队列如何声明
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
  // 步骤 1：统一用 JSON 收发：发布端把 JobQueued / EventBroadcast 转成 JSON，消费端再转回对象；两端用同一个转换器，字段才对得上。
  @Bean
  public Jackson2JsonMessageConverter mqMessageConverter() { // 创建 JSON 消息转换器，使任务和事件值对象能在发布者与消费者之间序列化传输。
    return new Jackson2JsonMessageConverter();
  }

  /**
   * 声明后台任务交换机，用路由键将任务通知发送到任务队列。
   *
   * @return 处理得到的 {@code DirectExchange} 对象，供调用链后续步骤使用
   */
  // 步骤 2：任务交换机用 direct（路由键完全相等才投递）；durable=true 表示 broker 重启后交换机还在。
  @Bean
  public DirectExchange mqJobExchange() { // 声明后台任务交换机，用路由键将任务通知发送到任务队列。
    return new DirectExchange(props.getJobExchange(), true, false);
  }

  /**
   * 声明后台任务队列，并配置死信相关参数。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  // 步骤 3：声明持久化任务队列，并提前挂好死信参数：消息被拒绝或重试耗尽时，broker 自动把它转去死信交换机，而不是直接丢掉。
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
  // 步骤 4：把队列按配置的路由键绑到交换机上，发布时 exchange + routingKey 对得上，消息才会进这个队列。
  @Bean
  public Binding mqJobBinding(Queue mqJobQueue, DirectExchange mqJobExchange) { // 将后台任务队列按配置路由键绑定到任务交换机。
    return BindingBuilder.bind(mqJobQueue).to(mqJobExchange).with(props.getJobRoutingKey());
  }

  /**
   * 声明失败消息使用的死信交换机。
   *
   * @return 处理得到的 {@code DirectExchange} 对象，供调用链后续步骤使用
   */
  // 步骤 5：死信交换机，专门接“处理不了”的消息。
  @Bean
  public DirectExchange mqDeadLetterExchange() { // 声明失败消息使用的死信交换机。
    return new DirectExchange(props.getDeadLetterExchange(), true, false);
  }

  /**
   * 声明死信队列，承接重试耗尽等无法继续处理的消息。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  // 步骤 6：死信队列，重试次数用完、或被消费者明确拒绝（不重回队列）的消息最终停在这里。
  // 它不会自动重投：等人看过原因再手动放回，避免一条坏消息在队列里无限打转。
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
  // 步骤 7：把死信队列绑到死信交换机，用的就是任务队列上配置的那个死信路由键。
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
  // 步骤 8：事件广播用 topic 交换机。topic 按路由键模式匹配，绑了同一个键的每个队列都会各收一份，天然就是扇出。
  @Bean
  public TopicExchange mqEventExchange() { // 声明跨实例事件广播交换机，使每个实例都能收到刷新通知。
    return new TopicExchange(props.getEventExchange(), true, false);
  }

  /**
   * 为本实例声明独立事件队列，避免多个实例竞争消费同一份广播。
   *
   * @return 处理得到的 {@code Queue} 对象，供调用链后续步骤使用
   */
  // 步骤 9：每个实例启动时向 broker 要一个随机名字的匿名队列：独占（exclusive，只有本实例这条连接能用）、断线自动删、不持久化。
  // 为什么不用一个共享队列：共享队列会被某一个实例抢走消息，做不到“每个实例都收到”；一实例一队列才能各收一份、互不抢。
  // 代价是实例掉线期间的消息会丢，但事件正文都在 event_outbox 表里，实例恢复后按游标/轮询补推。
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
  // 步骤 10：把本实例的匿名队列绑到广播交换机，路由键和发布端保持一致。
  @Bean
  public Binding mqEventBinding(Queue mqEventQueue, TopicExchange mqEventExchange) { // 将本实例事件队列绑定到广播交换机。
    return BindingBuilder.bind(mqEventQueue).to(mqEventExchange).with(props.getEventRoutingKey());
  }

  /**
   * 为本实例声明独立群聊队列，每个实例各收一份群聊消息广播后再推给本地连接。
   *
   * @return 本实例独立的匿名独占队列
   */
  @Bean
  public Queue mqGroupChatQueue() {
    return new org.springframework.amqp.core.AnonymousQueue();
  }

  /**
   * 将群聊队列绑定到广播交换机，使跨实例群聊消息扇出到所有存活实例。
   *
   * @param mqGroupChatQueue 本实例独立群聊队列
   * @param mqEventExchange 已声明的广播交换机
   * @return 群聊广播绑定
   */
  @Bean
  public Binding mqGroupChatBinding(Queue mqGroupChatQueue, TopicExchange mqEventExchange) {
    return BindingBuilder.bind(mqGroupChatQueue).to(mqEventExchange).with(props.getGroupChatRoutingKey());
  }

  /**
   * 装配消息发布模板、转换器及发布确认和退回处理。
   *
   * @param connectionFactory RabbitMQ 连接工厂
   * @param converter JSON 消息转换器
   * @param monitor 发布确认与退回监视器，把 broker 的 ack/nack 计入指标与告警
   * @return 处理得到的 {@code RabbitTemplate} 对象，供调用链后续步骤使用
   */
  // 步骤 11：装配发送模板：连接工厂 + JSON 转换器。
  @Bean
  public RabbitTemplate mqRabbitTemplate(
      ConnectionFactory connectionFactory, Jackson2JsonMessageConverter converter, MqPublishMonitor monitor) { // 装配消息发布模板、转换器及发布确认和退回处理。
    RabbitTemplate template = new RabbitTemplate(connectionFactory);
    template.setMessageConverter(converter);
    // 步骤 12：mandatory=true：消息到了交换机却没有队列匹配时，broker 会退回给发送方（触发退回回调），而不是悄悄丢掉。
    template.setMandatory(true);
    // 确认与退回都交给监视器：发送端因此能拿到 broker 侧的 ack/nack 统计，而不是只有单条日志。
    // 步骤 13：两个回调都注册上：确认回调收 ack/nack，退回回调收 returned；实现都在监视器里。
    template.setConfirmCallback(monitor);
    template.setReturnsCallback(monitor);
    return template;
  }
}
