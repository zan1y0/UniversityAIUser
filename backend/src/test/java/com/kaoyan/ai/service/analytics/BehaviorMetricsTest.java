/**
 * 文件说明：行为指标计算测试，验证学习时长、正确率和快照数据来源。
 */
package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BehaviorMetricsTest {
  private ObjectNode event(String name, String page, Object... props) { // 构造行为指标测试事件。
    ObjectNode node = obj();
    node.put("eventId", id());
    node.put("name", name);
    node.put("page", page);
    node.put("occurredAt", Instant.now().toString());
    node.set("props", obj(props));
    return node;
  }

  @Test
  void computesStudyMinutesAndAccuracy() { // 验证学习时长和作答正确率计算。
    List<ObjectNode> events = new ArrayList<>();
    events.add(event("page_leave", "/practice", "dwellMs", 600000L, "scrollPct", 80));
    for (int i = 0; i < 10; i++)
      events.add(event("answer_submit", "/practice", "correct", true, "elapsedMs", 60000L,
          "changedCount", 0, "attemptNo", 1, "kind", "singleChoice"));

    BehaviorMetrics.Computed computed = BehaviorMetrics.compute(events);
    ObjectNode metrics = computed.metrics();
    assertEquals(10, metrics.path("studyMinutes7d").asInt());
    assertEquals(1, metrics.path("activeDays7d").asInt());
    assertEquals(1.0, metrics.path("practiceAccuracy7d").asDouble(), 0.001);
    assertEquals(60.0, metrics.path("avgAnswerSeconds7d").asDouble(), 0.001);
    assertTrue(metrics.path("churnRisk").asDouble() >= 0);
  }

  @Test
  void snapshotCarriesDataSource() { // 验证行为快照携带数据来源。
    List<ObjectNode> events = new ArrayList<>();
    events.add(event("page_view", "/qa", "entry", "sidebar"));
    ObjectNode snapshot = BehaviorMetrics.snapshot(events, "user-1");
    assertEquals("USER_BEHAVIOR_TRACKING", snapshot.path("dataSource").asText());
    assertEquals("behavior_events", snapshot.path("derivedFrom").asText());
    assertTrue(snapshot.path("tags").isArray());
  }
}
