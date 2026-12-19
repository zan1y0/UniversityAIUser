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
 *埋点落库与两条队列各拿一份副本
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
  // 步骤 1：保存仓储，落库时用。
  public BehaviorEventConsumer(RecordRepository db) { // 初始化BehaviorEventConsumer，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 消费单条行为事件并落库。
   *
   * @param json 事件 JSON 原文
   */
  // 步骤 2：消费一条事件 JSON，解析后写进 behavior_events 表。
  @RabbitListener(
      queues = "${app.analytics.rabbit.event-queue:kaoyan.behavior.events}",
      autoStartup = "${app.analytics.rabbit.enabled:false}")
  public void onMessage(String json) { // 消费单条行为事件并落库。
    try {
      // 步骤 3：把消息体解析成 JSON 对象。
      ObjectNode event = (ObjectNode) parse(json);
      // 步骤 4：取出 userId 和 eventId，eventId 既是这张表的主键，也是去重的依据。
      String user = event.path("userId").asText("");
      String eventId = event.path("eventId").asText("");
      // 缺任何一个都没法落库（没有主键就判不了重），直接跳过这条。
      if (user.isBlank() || eventId.isBlank()) return;
      // 步骤 5：以 eventId 作主键插入。重复投递时数据库会因主键冲突直接拒绝，相当于自带去重，不会写进两条。
      db.create("behavior_events", eventId, user, event);
    } catch (Exception error) {
      // 步骤 6：主键冲突是正常现象（同一条事件可能被重复投递），静默忽略；
      // 其他异常只记告警、不往外抛——抛出去容器会不停重投这条坏消息。
      if (!String.valueOf(error.getMessage()).toLowerCase().contains("duplicate"))
        log.warn("行为事件落库失败", error);
    }
  }
}
