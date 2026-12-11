/**
 * 文件说明：Flink 推荐规则的边界测试（不启动 Flink 集群，直接验证纯函数）。
 */
package com.kaoyan.ai.flink;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

class RecommendationRulesTest {
  private static ObjectNode event(
      String aid, String vid, boolean correct, String difficulty, String ts, boolean viewed) {
    ObjectNode e = RecommendationRules.MAPPER.createObjectNode();
    e.put("eventType", "answer_submit");
    e.put("attemptId", aid);
    e.put("itemId", vid);
    e.put("userId", "stu");
    e.put("subjectId", "sub");
    e.put("knowledgeId", "leaf");
    e.put("kind", "singleChoice");
    e.put("difficulty", difficulty);
    e.put("correct", correct);
    e.put("viewedExplanation", viewed);
    e.put("independent", !viewed);
    e.put("timestamp", ts);
    return e;
  }

  private static ObjectNode fresh() {
    return RecommendationRules.MAPPER.createObjectNode();
  }

  @Test
  void threeDistinctEasyCorrectUpgradeToMedium() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 3; i++) {
      state = RecommendationRules.apply(state, event("a" + i, "v" + i, true, "easy", "2026-01-01T00:0" + i + ":00Z", false));
    }
    assertEquals(2, state.path("level").asInt());
    assertEquals("medium", state.path("targetDifficulty").asText());
    assertEquals("LEVEL_UP", state.path("trigger").asText());
    assertTrue(state.path("reason").asText().contains("连续独立答对 3 道基础题"));
  }

  @Test
  void repeatingSameQuestionThreeTimesDoesNotUpgrade() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 3; i++) {
      state = RecommendationRules.apply(state, event("a" + i, "same", true, "easy", "2026-01-01T00:0" + i + ":00Z", false));
    }
    assertEquals(1, state.path("level").asInt());
    assertEquals("easy", state.path("targetDifficulty").asText());
  }

  @Test
  void viewedExplanationDoesNotCountAsIndependent() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 3; i++) {
      state = RecommendationRules.apply(state, event("a" + i, "v" + i, true, "easy", "2026-01-01T00:0" + i + ":00Z", true));
    }
    assertEquals(1, state.path("level").asInt());
  }

  @Test
  void wrongMediumDemotesAndGivesImmediateReason() {
    ObjectNode state = fresh();
    state.put("level", 2);
    state.put("kind", "singleChoice");
    state.put("streak", 2);
    ObjectNode result =
        RecommendationRules.apply(state, event("a1", "v1", false, "medium", "2026-01-01T00:01:00Z", false));
    assertEquals(1, result.path("level").asInt());
    assertEquals("easy", result.path("targetDifficulty").asText());
    assertEquals("IMMEDIATE_PRACTICE", result.path("trigger").asText());
    assertTrue(result.path("reason").asText().contains("刚才这类题答错"));
  }

  @Test
  void duplicateAttemptIsIgnored() {
    ObjectNode state = fresh();
    ObjectNode e = event("a1", "v1", false, "medium", "2026-01-01T00:01:00Z", false);
    state = RecommendationRules.apply(state, e);
    ObjectNode again = RecommendationRules.apply(state, e);
    assertNull(again);
    assertEquals(1, state.path("stats").path("recentAttempts").asInt());
  }

  @Test
  void lateEventIsInsertedByOccurrenceTime() {
    ObjectNode state = fresh();
    state =
        RecommendationRules.apply(
            state, event("a2", "v2", true, "easy", "2026-01-01T00:10:00Z", false));
    ObjectNode late =
        RecommendationRules.apply(
            state, event("a1", "v1", true, "easy", "2026-01-01T00:01:00Z", false));
    assertEquals(2, late.path("stats").path("recentAttempts").asInt());
    assertEquals("a2", late.path("lastAttemptId").asText());
  }

  @Test
  void persistentWeaknessUsesLastFiveAndMinimumSample() {
    ObjectNode state = fresh();
    state.put("level", 2);
    state.put("kind", "singleChoice");
    for (int i = 1; i <= 5; i++) {
      state =
          RecommendationRules.apply(
              state,
              event("a" + i, "v" + i, i > 3, "easy", "2026-01-01T00:0" + i + ":00Z", false));
    }
    assertEquals(0.6, state.path("stats").path("errorRate").asDouble(), 0.001);
    assertEquals("PERSISTENT_WEAKNESS", state.path("trigger").asText());
    assertTrue(state.path("reason").asText().contains("错了 3 道"));
  }

  @Test
  void alternatingTwoQuestionsNeverUpgrades() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 6; i++) state = RecommendationRules.apply(state,
        event("a" + i, "v" + (i % 2), true, "easy", "2026-01-01T00:0" + i + ":00Z", false));
    assertEquals(1, state.path("level").asInt());
  }

  @Test
  void replayOrderDoesNotChangeLevelOrRecentStatistics() {
    ObjectNode first = event("a1", "v1", true, "easy", "2026-01-01T00:01:00Z", false);
    ObjectNode second = event("a2", "v2", false, "easy", "2026-01-01T00:02:00Z", false);
    ObjectNode third = event("a3", "v3", true, "easy", "2026-01-01T00:03:00Z", false);
    ObjectNode normal = RecommendationRules.apply(RecommendationRules.apply(RecommendationRules.apply(fresh(), first), second), third);
    ObjectNode late = RecommendationRules.apply(RecommendationRules.apply(RecommendationRules.apply(fresh(), third), first), second);
    assertEquals(normal.path("stats"), late.path("stats"));
    assertEquals(normal.path("level"), late.path("level"));
    assertEquals(normal.path("lastAttemptId"), late.path("lastAttemptId"));
  }

  @Test
  void questionTypesKeepSeparateProgress() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 3; i++) {
      ObjectNode e = event("a" + i, "v" + i, true, "easy", "2026-01-01T00:0" + i + ":00Z", false);
      if (i == 2) e.put("kind", "multipleChoice");
      state = RecommendationRules.apply(state, e);
    }
    assertEquals(1, state.path("level").asInt());
    assertEquals(2, state.path("streak").asInt());
  }

  @Test
  void wrongAnswerBreaksDistinctCorrectStreak() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 5; i++) state = RecommendationRules.apply(state,
        event("a" + i, "v" + i, i != 3, "easy", "2026-01-01T00:0" + i + ":00Z", false));
    assertEquals(1, state.path("level").asInt());
    assertEquals(2, state.path("streak").asInt());
  }

  @Test
  void maximumLevelIsCappedAndSettingsAreApplied() {
    ObjectNode state = fresh();
    for (int i = 1; i <= 4; i++) state = RecommendationRules.apply(state,
        event("a" + i, "v" + i, true, "hard", "2026-01-01T00:0" + i + ":00Z", false),
        new RecommendationRules.Settings(2, 2, 2, 0.5));
    assertEquals(3, state.path("level").asInt());
    assertEquals(2, state.path("stats").path("recentAttempts").asInt());
  }

  @Test
  void userSubjectAndLeafHaveDifferentKeys() throws Exception {
    ObjectNode e = event("a", "v", true, "easy", "2026-01-01T00:00:00Z", false);
    String key = LearningRecommendationJob.learningKey(e.toString());
    e.put("knowledgeId", "another-leaf");
    assertNotEquals(key, LearningRecommendationJob.learningKey(e.toString()));
    e.put("userId", "another-student");
    assertNotEquals(key, LearningRecommendationJob.learningKey(e.toString()));
  }

  @Test
  void singleErrorDoesNotDeclarePersistentWeakness() {
    ObjectNode state = RecommendationRules.apply(fresh(), event("a", "v", false,
        "medium", "2026-01-01T00:00:00Z", false));
    assertFalse(state.path("stats").path("persistentWeakness").asBoolean());
  }
}
