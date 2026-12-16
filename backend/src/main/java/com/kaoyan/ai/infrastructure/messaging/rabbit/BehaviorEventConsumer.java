/**
 * 文件说明：行为事件消费者，从 RabbitMQ 落库队列读取事件并写入聚合表，保证上报接口与持久化解耦。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 行为事件消费者：把落库队列里的消息写入 behavior_events，重复消息按主键忽略。
 *
 * <p>只消费 {@code kaoyan.behavior.events}，另一条 {@code kaoyan.behavior.flink} 队列留给实时计算，
 * 应用和 Flink 各拿一份副本，不会互相抢消息。</p>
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
  public BehaviorEventConsumer(RecordRepository db) { // 初始化BehaviorEventConsumer，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 消费单条行为事件并落库。
   *
   * @param json 事件 JSON 原文
   */
  @RabbitListener(
      queues = "${app.analytics.rabbit.event-queue:kaoyan.behavior.events}",
      autoStartup = "${app.analytics.rabbit.enabled:false}")
  public void onMessage(String json) { // 消费单条行为事件并落库。
    try {
      ObjectNode event = (ObjectNode) parse(json);
      String user = event.path("userId").asText("");
      String eventId = event.path("eventId").asText("");
      if (user.isBlank() || eventId.isBlank()) return;
      db.create("behavior_events", eventId, user, event);
    } catch (Exception error) {
      if (!String.valueOf(error.getMessage()).toLowerCase().contains("duplicate"))
        log.warn("行为事件落库失败", error);
    }
  }
}
