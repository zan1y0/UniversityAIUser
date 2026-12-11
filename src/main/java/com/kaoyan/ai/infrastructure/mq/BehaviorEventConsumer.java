/**
 * 文件说明：行为事件消费者，从 RabbitMQ 落库队列读取事件并写入聚合表，保证上报接口与持久化解耦。
 */
package com.kaoyan.ai.infrastructure.mq;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * 行为事件消费者：把落库队列里的消息写入 behavior_events，重复消息按主键忽略。
 *
 * <p>只消费 {@code kaoyan.behavior.events}，另一条 {@code kaoyan.behavior.flink} 队列留给实时计算，
 * 应用和 Flink 各拿一份副本，不会互相抢消息。</p>
 * <p>确认方式为手动：只有真正写进数据库（或确认是重复消息）才 ack；
 * 其它异常一律 nack 且不重回队列，由队列的 x-dead-letter-exchange 转进 {@code kaoyan.behavior.dlq}，
 * 避免“异常被吞掉、消息被自动确认、事件凭空消失”。</p>
 */
@Component
@ConditionalOnProperty(name = "app.analytics.rabbit.enabled", havingValue = "true")
public class BehaviorEventConsumer {
  private static final Logger log = LoggerFactory.getLogger(BehaviorEventConsumer.class);

  private final RecordRepository db;

  /**
   * 创建消费者。
   *
   * @param db 聚合表仓储
   */
  public BehaviorEventConsumer(RecordRepository db) {
    this.db = db;
  }

  /**
   * 消费单条行为事件并落库。
   *
   * @param json 事件 JSON 原文
   * @param channel 当前消费通道，用于手动确认
   * @param deliveryTag 消息投递序号
   */
  @RabbitListener(
      queues = "${app.analytics.rabbit.event-queue:kaoyan.behavior.events}",
      containerFactory = "behaviorListenerContainerFactory",
      autoStartup = "${app.analytics.rabbit.enabled:false}")
  public void onMessage(
      String json, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag)
      throws IOException {
    try {
      ObjectNode event = (ObjectNode) parse(json);
      String user = event.path("userId").asText("");
      String eventId = event.path("eventId").asText("");
      if (user.isBlank() || eventId.isBlank()) {
        log.warn("行为事件缺少 userId 或 eventId，转死信队列");
        channel.basicNack(deliveryTag, false, false);
        return;
      }
      db.create("behavior_events", eventId, user, event);
      channel.basicAck(deliveryTag, false);
    } catch (Exception error) {
      if (String.valueOf(error.getMessage()).toLowerCase().contains("duplicate")) {
        // 队列重复投递是正常现象，按主键幂等直接确认。
        channel.basicAck(deliveryTag, false);
        return;
      }
      log.warn("行为事件落库失败，转死信队列 tag={}", deliveryTag, error);
      channel.basicNack(deliveryTag, false, false);
    }
  }
}
