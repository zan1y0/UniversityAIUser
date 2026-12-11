/**
 * 文件说明：行为采集链路集成测试，覆盖上报 → 投递 → 落库 → 特征快照的完整闭环。
 */
package com.kaoyan.ai.service.behavior;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.infrastructure.mq.BehaviorEventPublisher;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * 端到端链路测试：用内存仓储替代 MySQL，用同步发布器模拟队列扇出，
 * 验证前端真实上报的事件名能够通过校验、落库，并最终算出非零特征。
 */
class BehaviorPipelineTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String USER = "11111111-1111-4111-8111-111111111111";

  /** 前端会真实上报的事件名，必须全部在后端字典内；缺失即代表埋点被静默拒收。 */
  private static final List<String> FRONTEND_EVENTS = List.of(
      "page_view", "page_leave", "answer_submit", "qa_ask", "exam_session",
      "task_complete", "plan_generate", "plan_confirm", "practice_start", "wrong_review",
      "explanation_view", "recommendation_click", "card_exposure", "share", "like_toggle",
      "favorite_toggle", "api_error");

  @Test
  void frontendEventNamesAreAllKnown() {
    for (String name : FRONTEND_EVENTS)
      assertTrue(BehaviorEventCatalog.known(name), "前端上报的事件名不在字典内：" + name);
    // 旧埋点发的 dwell 必须被拒收，防止再次出现“学习时长恒为 0”而不自知。
    assertFalse(BehaviorEventCatalog.known("dwell"));
  }

  @Test
  void acceptedBatchBecomesFeatureSnapshot() {
    RecordRepository db = mock(RecordRepository.class);
    when(db.find(eq("behavior_events"), anyString(), anyString())).thenReturn(Optional.empty());
    List<ObjectNode> stored = new ArrayList<>();
    doAnswer(
            invocation -> {
              stored.add(((JsonNode) invocation.getArgument(3)).deepCopy());
              return null;
            })
        .when(db)
        .create(eq("behavior_events"), anyString(), anyString(), any(JsonNode.class));

    BehaviorIngestService service =
        new BehaviorIngestService(db, memoryPublisher(db), new BehaviorRateLimiter(), true);

    ObjectNode receipt = service.ingest(USER, batch());
    assertEquals(12, receipt.path("accepted").asInt());
    assertEquals(0, receipt.path("rejected").size());
    assertEquals(12, stored.size());

    ObjectNode feature = BehaviorMetrics.snapshot(stored, USER, "7d");
    ObjectNode metrics = (ObjectNode) feature.path("metrics");
    assertEquals(10, metrics.path("studyMinutes7d").asInt(), "10 分钟有效停留应被计入");
    assertEquals(10, metrics.path("studyMinutesToday").asInt());
    assertEquals(1.0, metrics.path("practiceAccuracy7d").asDouble(), 0.001);
    assertEquals(60.0, metrics.path("avgAnswerSeconds7d").asDouble(), 0.001);
    assertEquals(1, metrics.path("currentStreakDays").asInt());
    assertTrue(feature.path("tags").size() > 0, "标签不应为空");
    assertEquals("USER_BEHAVIOR_TRACKING", feature.path("dataSource").asText());
    assertEquals("7d", feature.path("window").asText());

    ObjectNode realtime = BehaviorMetrics.snapshot(stored, USER, "realtime");
    assertEquals("realtime", realtime.path("window").asText());
    assertEquals(
        metrics.path("studyMinutes7d").asInt(),
        realtime.path("metrics").path("studyMinutes7d").asInt());
  }

  @Test
  void unknownAndOutOfRangeEventsAreRejectedIndividually() {
    RecordRepository db = mock(RecordRepository.class);
    when(db.find(eq("behavior_events"), anyString(), anyString())).thenReturn(Optional.empty());
    BehaviorIngestService service =
        new BehaviorIngestService(db, memoryPublisher(db), new BehaviorRateLimiter(), true);

    ObjectNode body = batch();
    ((ArrayNode) body.path("events"))
        .add(event("dwell", "/practice", "dwellMs", 600000))
        .add(event("answer_submit", "/practice", "correct", true));
    ObjectNode stale = event("page_view", "/qa", "entry", "route");
    stale.put("occurredAt", Instant.now().minusSeconds(30L * 86400).toString());
    ((ArrayNode) body.path("events")).add(stale);

    ObjectNode receipt = service.ingest(USER, body);
    // 合法的 answer_submit 照常接收；dwell 与超期事件单独进入 rejected。
    assertEquals(13, receipt.path("accepted").asInt());
    assertEquals(2, receipt.path("rejected").size());
    Set<String> reasons = new HashSet<>();
    receipt.path("rejected").forEach(node -> reasons.add(node.path("reason").asText()));
    assertTrue(reasons.contains("UNKNOWN_EVENT"));
    assertTrue(reasons.contains("TIME_OUT_OF_RANGE"));
  }

  @Test
  void disabledCollectionReturns503() {
    RecordRepository db = mock(RecordRepository.class);
    BehaviorIngestService service =
        new BehaviorIngestService(db, memoryPublisher(db), new BehaviorRateLimiter(), false);
    ApiException error = assertThrows(ApiException.class, () -> service.ingest(USER, batch()));
    assertEquals(503, error.status());
    assertEquals("COLLECTION_DISABLED", error.code());
  }

  @Test
  void sixtyFirstBatchIsRateLimited() {
    RecordRepository db = mock(RecordRepository.class);
    when(db.find(eq("behavior_events"), anyString(), anyString())).thenReturn(Optional.empty());
    BehaviorIngestService service =
        new BehaviorIngestService(db, memoryPublisher(db), new BehaviorRateLimiter(), true);
    for (int i = 0; i < 60; i++) service.ingest(USER, batch());
    ApiException error = assertThrows(ApiException.class, () -> service.ingest(USER, batch()));
    assertEquals(429, error.status());
    assertEquals("RATE_LIMITED", error.code());
  }

  /** 同步发布器：投递到队列的动作直接当作被消费落库，模拟 events 队列的消费者。 */
  private static BehaviorEventPublisher memoryPublisher(RecordRepository db) {
    return new BehaviorEventPublisher() {
      @Override
      public void publish(String user, List<ObjectNode> events) {
        for (ObjectNode event : events)
          db.create("behavior_events", event.path("eventId").asText(), user, event);
      }

      @Override
      public String topic() {
        return "memory:behavior_events";
      }
    };
  }

  /** 一批 12 条事件：1 条 10 分钟停留、10 条正确处理、1 条答疑。 */
  private ObjectNode batch() {
    ObjectNode body = MAPPER.createObjectNode();
    body.put("sessionId", UUID.randomUUID().toString());
    body.put("appVersion", "web-learning-1.0");
    body.put("sentAt", Instant.now().toString());
    ArrayNode events = body.putArray("events");
    events.add(event("page_leave", "/practice", "dwellMs", 600000L, "scrollPct", 80));
    for (int i = 0; i < 10; i++)
      events.add(event("answer_submit", "/practice", "correct", true, "elapsedMs", 60000L,
          "kind", "singleChoice"));
    events.add(event("qa_ask", "/qa", "inputChars", 30, "cancelled", false));
    return body;
  }

  private ObjectNode event(String name, String page, Object... props) {
    ObjectNode node = MAPPER.createObjectNode();
    node.put("eventId", UUID.randomUUID().toString());
    node.put("name", name);
    node.put("occurredAt", Instant.now().toString());
    node.put("page", page);
    ObjectNode propsNode = node.putObject("props");
    for (int i = 0; i < props.length; i += 2) {
      Object value = props[i + 1];
      if (value instanceof Boolean bool) propsNode.put(props[i].toString(), bool);
      else if (value instanceof Number number) propsNode.put(props[i].toString(), number.longValue());
      else propsNode.put(props[i].toString(), String.valueOf(value));
    }
    return node;
  }
}
