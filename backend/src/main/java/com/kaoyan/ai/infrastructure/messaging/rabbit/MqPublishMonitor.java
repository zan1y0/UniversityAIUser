/**
 * 文件说明：消息发布确认监视器，统计 broker 的 ack/nack 与不可路由退回，并记录最近一次失败，供指标与告警使用。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 发布端确认监视器：把 broker 的 ack/nack 和不可路由退回接进“发送确认”闭环。
 *
 * <p>生产端（前端待发队列 + 服务端幂等落库）→ broker（发布确认、持久化队列）→ 消费端（重试、死信、数据库事实源）
 * 三段的中间一段此前只有日志，无法统计也无法告警。本类注册为 {@link RabbitTemplate.ConfirmCallback}
 * 与 {@link RabbitTemplate.ReturnsCallback}：确认结果计入 Micrometer 指标，nack 与退回各记一条告警并保留最近一次原因，
 * 消息丢失由 jobs/event_outbox 表与轮询兜底，不在这里重发，避免重复投递。
 *
 * 消息发布确认监视器，统计 broker 的 ack/nack 与不可路由退回，并记录最近一次失败，供指标与告警使用。
 * <p>主要协作依赖：{@code MeterRegistry registry}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class MqPublishMonitor implements RabbitTemplate.ConfirmCallback, RabbitTemplate.ReturnsCallback {

  private static final Logger log = LoggerFactory.getLogger(MqPublishMonitor.class);

  private final Counter ack;
  private final Counter nack;
  private final Counter returned;
  private volatile String lastFailure;
  private volatile Instant lastFailureAt;

  /**
   * 创建监视器并注册三个确认计数指标。
   *
   * @param registry Micrometer 指标注册表
   */
  public MqPublishMonitor(MeterRegistry registry) { // 初始化MqPublishMonitor，注册确认计数指标。
    this.ack = Counter.builder("mq.publish.confirmed").description("broker 确认已落盘的消息数")
        .tag("result", "ack").register(registry);
    this.nack = Counter.builder("mq.publish.confirmed").description("broker 拒绝或丢失的消息数")
        .tag("result", "nack").register(registry);
    this.returned = Counter.builder("mq.publish.returned").description("无法路由到队列而被退回的消息数")
        .register(registry);
  }

  /**
   * broker 确认回调：ack 只计数，nack 额外记录原因并告警。
   *
   * @param correlationData 发布时携带的关联数据，其 id 标明这条消息的业务含义
   * @param acknowledged broker 是否确认
   * @param cause 未确认原因，确认成功时为 null
   */
  @Override
  public void confirm(CorrelationData correlationData, boolean acknowledged, String cause) { // broker 确认回调：ack 只计数，nack 记录原因并告警。
    if (acknowledged) {
      ack.increment();
      return;
    }
    nack.increment();
    String id = correlationData == null ? "unknown" : correlationData.getId();
    lastFailure = "nack " + id + "：" + cause;
    lastFailureAt = Instant.now();
    log.warn("MQ 发布未被 broker 确认：id={} cause={}；任务与事件仍由 jobs/event_outbox 表和轮询兜底", id, cause);
  }

  /**
   * 不可路由退回回调：交换机没有匹配队列时触发，说明拓扑声明缺失或路由键配置错误。
   *
   * @param returned 退回消息，含交换机、路由键和回复码
   */
  @Override
  public void returnedMessage(ReturnedMessage returned) { // 不可路由退回回调，说明拓扑或路由键配置缺失。
    this.returned.increment();
    lastFailure = "returned " + returned.getExchange() + "/" + returned.getRoutingKey()
        + " code=" + returned.getReplyCode();
    lastFailureAt = Instant.now();
    log.warn("MQ 消息无法路由：exchange={} routingKey={} code={}，由数据库轮询兜底",
        returned.getExchange(), returned.getRoutingKey(), returned.getReplyCode());
  }

  /**
   * 最近一次未确认或退回的说明，供健康检查与人工排查使用。
   *
   * @return 最近一次失败说明；从未失败时返回 null
   */
  public String lastFailure() { // 读取最近一次发布失败说明。
    return lastFailure;
  }

  /**
   * 最近一次发布失败的时间。
   *
   * @return 失败时间；从未失败时返回 null
   */
  public Instant lastFailureAt() { // 读取最近一次发布失败时间。
    return lastFailureAt;
  }
}