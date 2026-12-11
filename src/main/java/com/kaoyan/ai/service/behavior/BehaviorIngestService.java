/**
 * 文件说明：行为事件接入服务，完成校验、属性清洗、幂等去重与投递，返回本批处理回执。
 */
package com.kaoyan.ai.service.behavior;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.infrastructure.mq.BehaviorEventPublisher;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 行为事件接入服务：把前端埋点批次校验后投递到下游。
 * <p>单条不合法只进入 rejected，不阻断同批其它事件；重复 eventId 计入 duplicate。</p>
 */
@Service
public class BehaviorIngestService {
  private static final int MAX_EVENTS = 50;
  private static final int MAX_BODY_BYTES = 65536;
  private static final int MAX_PROPS_BYTES = 2048;

  private final RecordRepository db;
  private final BehaviorEventPublisher publisher;
  private final com.kaoyan.ai.infrastructure.learning.LearningEventOutbox outbox;
  private final BehaviorRateLimiter limiter;
  private final boolean collectEnabled;

  /**
   * 创建行为接入服务。
   *
   * @param db 聚合表仓储，用于幂等去重
   * @param publisher 下游发布器，队列不可用时自动降级直写
   * @param outbox 学习推荐行为流发件箱，供 Kafka 旁路投递
   * @param limiter 单用户上报限流
   * @param collectEnabled 采集总开关，关闭时上报接口返回 503
   */
  @Autowired
  public BehaviorIngestService(
      RecordRepository db,
      BehaviorEventPublisher publisher,
      com.kaoyan.ai.infrastructure.learning.LearningEventOutbox outbox,
      BehaviorRateLimiter limiter,
      @Value("${app.analytics.collect.enabled:true}") boolean collectEnabled) {
    this.db = db;
    this.publisher = publisher;
    this.outbox = outbox;
    this.limiter = limiter;
    this.collectEnabled = collectEnabled;
  }

  /**
   * 不接学习推荐旁路的构造方式：行为流只走原有多下游投递，发件箱留空。
   *
   * @param db 聚合表仓储，用于幂等去重
   * @param publisher 下游发布器，队列不可用时自动降级直写
   * @param limiter 单用户上报限流
   * @param collectEnabled 采集总开关
   */
  public BehaviorIngestService(
      RecordRepository db,
      BehaviorEventPublisher publisher,
      BehaviorRateLimiter limiter,
      boolean collectEnabled) {
    this(db, publisher, null, limiter, collectEnabled);
  }

  /**
   * 接收并处理一批行为事件。
   *
   * @param user 当前登录用户
   * @param body 请求体，包含 sessionId、appVersion、sentAt、events
   * @return 处理回执
   */
  @org.springframework.transaction.annotation.Transactional
  public ObjectNode ingest(String user, JsonNode body) {
    if (!collectEnabled)
      throw new ApiException(503, "COLLECTION_DISABLED", "行为采集已关闭");
    if (body == null || !body.isObject())
      throw new ApiException(400, "INVALID_REQUEST", "请求体必须是对象");
    JsonNode events = body.path("events");
    if (!events.isArray() || events.isEmpty())
      throw new ApiException(400, "INVALID_REQUEST", "events 必须包含 1-50 条事件");
    if (events.size() > MAX_EVENTS)
      throw new ApiException(400, "INVALID_REQUEST", "单批最多 50 条事件");
    if (body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_BODY_BYTES)
      throw new ApiException(413, "PAYLOAD_TOO_LARGE", "单批不超过 64KB");
    limiter.check(user, events.size());

    String sessionId = body.path("sessionId").asText("");
    String appVersion = body.path("appVersion").asText("");
    if (sessionId.isBlank() || sessionId.length() > 64)
      throw new ApiException(400, "INVALID_REQUEST", "sessionId 缺失或过长");
    if (appVersion.isBlank() || appVersion.length() > 32)
      throw new ApiException(400, "INVALID_REQUEST", "appVersion 缺失或过长");

    Instant now = Instant.now();
    Instant earliest = now.minus(7, ChronoUnit.DAYS);
    Instant latest = now.plus(5, ChronoUnit.MINUTES);

    int accepted = 0;
    int duplicate = 0;
    int dropped = 0;
    ArrayNode rejected = arr();
    List<ObjectNode> batch = new ArrayList<>();
    Set<String> eventIds = new HashSet<>();
    db.lockOwner(user);

    for (JsonNode item : events) {
      String eventId = item.path("eventId").asText("");
      String name = item.path("name").asText("");
      String page = item.path("page").asText("");
      JsonNode props = item.path("props");

      if (!isUuid(eventId)) {
        rejected.add(reject(eventId, "INVALID_PROPS"));
        continue;
      }
      if ("answer_submit".equals(name)) {
        rejected.add(reject(eventId, "SERVER_EVENT_ONLY"));
        continue;
      }
      if (!BehaviorEventCatalog.known(name)) {
        rejected.add(reject(eventId, "UNKNOWN_EVENT"));
        continue;
      }
      Instant occurredAt = parseInstant(item.path("occurredAt").asText(""));
      if (occurredAt == null || occurredAt.isBefore(earliest) || occurredAt.isAfter(latest)) {
        rejected.add(reject(eventId, "TIME_OUT_OF_RANGE"));
        continue;
      }
      if (!page.matches("^/[^\\s?#]*$") || page.length() > 128) {
        rejected.add(reject(eventId, "INVALID_PROPS"));
        continue;
      }
      if (props.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_PROPS_BYTES) {
        rejected.add(reject(eventId, "TOO_LARGE"));
        continue;
      }
      if (db.find("behavior_events", eventId, user).isPresent() || !eventIds.add(eventId)
          || (outbox != null && outbox.payload(eventId) != null)) {
        duplicate++;
        continue;
      }

      BehaviorEventCatalog.Sanitized sanitized = BehaviorEventCatalog.sanitize(name, props);
      dropped += sanitized.dropped();
      String module = item.path("module").asText("");
      if (module.isBlank()) module = BehaviorEventCatalog.moduleOf(page);

      ObjectNode payload = obj();
      payload.put("eventId", eventId);
      payload.put("userId", user);
      payload.put("sessionId", sessionId);
      payload.put("name", name);
      payload.put("eventType", name);
      payload.put("timestamp", occurredAt.toString());
      payload.put("occurredAt", occurredAt.toString());
      payload.put("receivedAt", now.toString());
      payload.put("page", page);
      if (module == null || module.isBlank()) payload.putNull("module");
      else payload.put("module", module);
      payload.set("props", sanitized.props());
      payload.put("appVersion", appVersion);
      for (String field : List.of("itemId", "itemType", "source", "recommendationId", "attemptId",
          "subjectId", "knowledgeId", "kind", "difficulty")) {
        String value = item.path(field).asText("");
        if (!value.isBlank() && value.length() <= 64) payload.put(field, value);
      }
      batch.add(payload);
      accepted++;
    }

    publisher.publish(user, batch);
    if (outbox != null) {
      for (ObjectNode event : batch) outbox.enqueue(user, event.path("eventType").asText(), event);
    }

    ObjectNode receipt = obj();
    receipt.put("accepted", accepted);
    receipt.put("duplicate", duplicate);
    receipt.put("droppedProps", dropped);
    receipt.set("rejected", rejected);
    receipt.put("queuedAt", now.toString());
    receipt.put("topic", publisher.topic());
    return receipt;
  }

  private ObjectNode reject(String eventId, String reason) {
    return obj("eventId", eventId, "reason", reason);
  }

  private boolean isUuid(String value) {
    try {
      UUID.fromString(value);
      return true;
    } catch (Exception error) {
      return false;
    }
  }

  private Instant parseInstant(String value) {
    try {
      return Instant.parse(value);
    } catch (Exception error) {
      return null;
    }
  }
}
