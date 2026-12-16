/**
 * 文件说明：行为事件直写实现，未启用消息队列时把事件直接写入聚合表，保证本地链路可运行。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.service.analytics.BehaviorEventPublisher;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 行为事件直写实现：逐条写入 behavior_events。
 * <p>启用条件：app.analytics.rabbit.enabled 缺失或为 false，即没有启用消息队列时的默认实现。</p>
 */
@Component
@ConditionalOnProperty(name = "app.analytics.rabbit.enabled", havingValue = "false",
    matchIfMissing = true)
public class JdbcBehaviorEventPublisher implements BehaviorEventPublisher {
  private final RecordRepository db;

  public JdbcBehaviorEventPublisher(RecordRepository db) { // 初始化JdbcBehaviorEventPublisher，保存依赖或初始数据。
    this.db = db;
  }

  @Override
  public void publish(String user, List<ObjectNode> events) { // 通过数据库写入行为事件。
    for (ObjectNode event : events)
      db.create("behavior_events", event.path("eventId").asText(), user, event);
  }

  @Override
  public String topic() { // 返回行为事件发布使用的主题名称。
    return "jdbc.behavior_events";
  }
}
