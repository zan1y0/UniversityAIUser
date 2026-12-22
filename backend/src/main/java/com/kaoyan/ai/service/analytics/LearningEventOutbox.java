/**
 * 文件说明：学习行为事务性待投递箱，Kafka 离线时先落库，后台任务指数退避补发。
 */
package com.kaoyan.ai.service.analytics;

import com.kaoyan.ai.infrastructure.messaging.kafka.LearningKafkaConfig;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 与答题保存处于同一数据库事务的 outbox。事件只在事务提交后可见，避免“答案已存、事件丢失”。
 */
@Component
public class LearningEventOutbox {
  private static final Logger log = LoggerFactory.getLogger(LearningEventOutbox.class);

  private final JdbcTemplate jdbc;
  private final ObjectProvider<KafkaTemplate<String, String>> templateProvider;
  private final String topic;
  private final boolean enabled;
  private volatile long pauseUntil;

  public LearningEventOutbox(
      JdbcTemplate jdbc,
      ObjectProvider<KafkaTemplate<String, String>> templateProvider,
      @Value("${app.learning.kafka.topic:" + LearningKafkaConfig.DEFAULT_TOPIC + "}") String topic,
      @Value("${app.learning.kafka.enabled:false}") boolean enabled) { // 初始化LearningEventOutbox，保存依赖或初始数据。
    this.jdbc = jdbc;
    this.templateProvider = templateProvider;
    this.topic = topic;
    this.enabled = enabled;
  }

  /** 在调用方事务内写入待发送事件；id 使用业务事件 ID，重复调用保持幂等。 */
  @Transactional
  public void enqueue(String user, String eventType, ObjectNode payload) { // 在调用方事务内写入待发送事件。
    String id = payload.path("eventId").asText();
    if (id.isBlank()) id = UUID.randomUUID().toString();
    Integer exists =
        jdbc.queryForObject("SELECT COUNT(*) FROM learning_outbox WHERE id = ?", Integer.class, id);
    if (exists != null && exists > 0) return;
    jdbc.update(
        "INSERT INTO learning_outbox (id, owner_id, event_type, payload, status, attempts, next_attempt_at, created_at) "
            + "VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?)",
        id,
        user,
        eventType,
        payload.toString(),
        Timestamp.from(Instant.now()),
        Timestamp.from(Instant.now()));
  }

  /** 后台补发：每次取 50 条，失败指数退避，最长 60 秒。 */
  @Scheduled(fixedDelayString = "${app.learning.kafka.relay-interval-ms:2000}")
  public void relay() { // 后台补发：每次取 50 条，失败指数退避，最长 60 秒。
    if (!enabled) return;
    if (System.currentTimeMillis() < pauseUntil) return;
    KafkaTemplate<String, String> template = templateProvider.getIfAvailable();
    if (template == null) return;
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "SELECT id, owner_id, payload, attempts FROM learning_outbox "
                + "WHERE status = 'PENDING' AND next_attempt_at <= ? ORDER BY created_at LIMIT 50",
            Timestamp.from(Instant.now()));
    if (rows.isEmpty()) return;
    for (Map<String, Object> row : rows) {
      String id = String.valueOf(row.get("id"));
      String owner = String.valueOf(row.get("owner_id"));
      String payload = String.valueOf(row.get("payload"));
      int attempts = ((Number) row.get("attempts")).intValue();
      try {
        template.send(topic, owner, payload).get(8, java.util.concurrent.TimeUnit.SECONDS);
        pauseUntil = 0L;
        jdbc.update(
            "UPDATE learning_outbox SET status = 'SENT', sent_at = ?, attempts = attempts + 1, last_error = NULL WHERE id = ?",
            Timestamp.from(Instant.now()),
            id);
      } catch (Exception e) {
        int next = Math.min(attempts + 1, 6);
        long delay = Math.min(60L, 1L << next);
        jdbc.update(
            "UPDATE learning_outbox SET attempts = attempts + 1, next_attempt_at = ?, last_error = ? WHERE id = ?",
            Timestamp.from(Instant.now().plusSeconds(delay)),
            truncate(e.getMessage()),
            id);
        // Kafka 集群不可用时，一轮投递失败即可说明 broker 不可达；暂停补发，避免每轮都等待超时。
        pauseUntil = System.currentTimeMillis() + 15_000L;
        log.warn("Kafka 暂不可用，学习事件补发暂停 15 秒：{}", e.getMessage());
        break;
      }
    }
  }

  private static String truncate(String value) { // 截断过长的错误信息以便保存。
    if (value == null) return null;
    return value.length() > 480 ? value.substring(0, 480) : value;
  }

  /** 测试与运维查询用：返回待发送数量。 */
  public int pending() { // 测试与运维查询用：返回待发送数量。
    Integer n =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM learning_outbox WHERE status = 'PENDING'", Integer.class);
    return n == null ? 0 : n;
  }

  /** 测试辅助：读取事件 JSON。 */
  public JsonNode payload(String id) { // 测试辅助：读取事件 JSON。
    List<String> rows =
        jdbc.queryForList(
            "SELECT payload FROM learning_outbox WHERE id = ?", String.class, id);
    return rows.isEmpty() ? null : Jsons.parse(rows.get(0));
  }
}
