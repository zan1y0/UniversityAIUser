/**
 * 文件说明：消费 Flink 输出的推荐依据快照，做幂等、乱序保护后写入 recommendation_state。
 */
package com.kaoyan.ai.infrastructure.messaging.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 按 Flink 的去重事实数量 revision 接受新快照，恢复重放和重复输出保持幂等。
 * Kafka 关闭时该消费者不启动，但答题与历史记录仍正常写入数据库。
 */
@Component
@ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
public class RecommendationStateConsumer {

  private final RecordRepository db;

  public RecommendationStateConsumer(RecordRepository db) { // 初始化RecommendationStateConsumer，保存依赖或初始数据。
    this.db = db;
  }

  @KafkaListener(
      topics = "${app.learning.kafka.state-topic:" + LearningKafkaConfig.DEFAULT_STATE_TOPIC + "}",
      groupId = "${app.learning.kafka.group-id:kaoyan-learning-api}",
      containerFactory = "learningKafkaListenerContainerFactory",
      autoStartup = "${app.learning.kafka.enabled:false}")
  public void onState(String message) { // 消费推荐状态消息并按版本保存用户推荐快照。
    JsonNode node = Jsons.parse(message);
    if (node == null || !node.isObject()) throw new IllegalArgumentException("无效推荐快照");
    apply((ObjectNode) node);
  }

  /** 供单元测试直接调用。 */
  public synchronized void apply(ObjectNode incoming) { // 供单元测试直接调用。
    String user = incoming.path("userId").asText();
    String subject = incoming.path("subjectId").asText();
    String knowledge = incoming.path("knowledgeId").asText();
    String kind = incoming.path("kind").asText();
    if (user.isBlank() || subject.isBlank() || knowledge.isBlank() || kind.isBlank()) return;
    String id = stateId(user, subject, knowledge, kind);
    String incomingAt = incoming.path("updatedAt").asText();

    ObjectNode existing = db.find("recommendation_state", id, user).orElse(null);
    if (existing != null) {
      long revision = incoming.path("revision").asLong();
      if (revision > 0 && revision <= existing.path("revision").asLong()) return;
      if (revision == 0 && compareTime(incomingAt, existing.path("updatedAt").asText()) < 0) return;
      incoming.put("version", existing.path("version").asInt(1) + 1);
      db.update("recommendation_state", id, user, incoming, existing.path("version").asInt(1));
      return;
    }

    incoming.put("version", 1);
    db.create("recommendation_state", id, user, incoming);
  }

  public static String stateId(String user, String subject, String knowledge, String kind) { // 根据推荐状态维度生成稳定的记录 ID。
    return "rs-"
        + UUID.nameUUIDFromBytes(
                (user + "|" + subject + "|" + knowledge + "|" + kind)
                    .getBytes(StandardCharsets.UTF_8))
            .toString();
  }

  private static int compareTime(String a, String b) { // 比较推荐快照时间以判断更新先后。
    try {
      Instant left = Instant.parse(a);
      Instant right = Instant.parse(b);
      return left.compareTo(right);
    } catch (Exception e) {
      return a.compareTo(b);
    }
  }

  /** 读取某学生的全部推荐状态（供后端选题）。 */
  public List<ObjectNode> states(String user) { // 读取某学生的全部推荐状态（供后端选题）。
    List<ObjectNode> result = new ArrayList<>();
    for (ObjectNode node : db.list("recommendation_state", user)) result.add(node);
    return result;
  }
}
