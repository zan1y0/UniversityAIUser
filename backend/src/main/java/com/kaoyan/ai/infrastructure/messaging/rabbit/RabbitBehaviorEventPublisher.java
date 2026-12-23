/**
 * 文件说明：行为事件 RabbitMQ 发布实现，启用队列时投递到交换机，broker 不可用时降级直写数据库。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.service.analytics.BehaviorEventPublisher;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 行为事件 RabbitMQ 发布实现：每条事件单独投递，路由键固定，由交换机扇出到落库队列和实时计算队列。
 *
 * <p>投递失败不吞数据：首个事件失败即判定 broker 不可用，剩余事件转直写 behavior_events，
 * 保证上报接口仍然成功，事件不会因为队列故障丢失。</p>
 */
@Component
@ConditionalOnProperty(name = "app.analytics.rabbit.enabled", havingValue = "true")
public class RabbitBehaviorEventPublisher implements BehaviorEventPublisher {
  private static final Logger log = LoggerFactory.getLogger(RabbitBehaviorEventPublisher.class);

  private final RabbitTemplate template;
  private final BehaviorRabbitProperties props;
  private final RecordRepository db;

  /**
   * 创建发布器。
   *
   * @param template 行为事件发送模板
   * @param props 行为事件队列配置
   * @param db 聚合表仓储，用于 broker 不可用时降级写入
   */
  public RabbitBehaviorEventPublisher(
      @Qualifier("behaviorRabbitTemplate") RabbitTemplate template,
      BehaviorRabbitProperties props,
      RecordRepository db) { // 初始化RabbitBehaviorEventPublisher，保存依赖或初始数据。
    this.template = template;
    this.props = props;
    this.db = db;
  }

  @Override
  public void publish(String user, List<ObjectNode> events) { // 通过 RabbitMQ 发布行为事件。
    boolean queueAvailable = true;
    for (ObjectNode event : events) {
      if (queueAvailable) {
        try {
          template.convertAndSend(props.getExchange(), props.getRoutingKey(), event.toString());
          continue;
        } catch (Exception error) {
          queueAvailable = false;
          log.warn("行为事件投递失败，后续事件降级直写 user={}", user, error);
        }
      }
      db.create("behavior_events", event.path("eventId").asText(), user, event);
    }
  }

  @Override
  public String topic() { // 返回行为事件发布使用的主题名称。
    return "rabbit:" + props.getEventQueue();
  }
}
