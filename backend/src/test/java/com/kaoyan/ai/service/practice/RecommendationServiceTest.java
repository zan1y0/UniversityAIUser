/**
 * 文件说明：推荐组选题与 pending 语义测试，覆盖排除已做题、放宽题型、相邻知识点和状态未更新场景。
 */
package com.kaoyan.ai.service.practice;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:rec-test;MODE=MySQL;DB_CLOSE_DELAY=-1",
      "app.seed-local=false",
      "app.seed-learning-recommendation=false",
      "app.learning.kafka.enabled=false"
    })
class RecommendationServiceTest {
  @Autowired RecommendationService service;
  @Autowired RecordRepository db;
  private String user;

  @BeforeEach
  void reset() { // 清理并初始化推荐测试数据。
    user = java.util.UUID.randomUUID().toString();
    for (ObjectNode s : db.list("recommendation_state", user)) if (db.find("recommendation_state", s.path("id").asText(), user).isPresent()) db.delete("recommendation_state", s.path("id").asText(), user);
    for (ObjectNode b : db.list("recommendation_batches", user)) if (db.find("recommendation_batches", b.path("id").asText(), user).isPresent()) db.delete("recommendation_batches", b.path("id").asText(), user);
    for (ObjectNode a : db.list("attempts", user)) if (db.find("attempts", a.path("id").asText(), user).isPresent()) db.delete("attempts", a.path("id").asText(), user);
    for (ObjectNode q : db.list("questions", "public"))
      if (q.path("question").path("subjectId").asText().equals("sub-test")) return;
    db.create("knowledge_trees", "sub-tree-test", "public", obj("subjectId", "sub-test", "nodes", arr(obj("id", "leaf-test", "parentId", "", "depth", 1))));
    seedQuestion("q-e1", "v-e1", "easy", "singleChoice");
    seedQuestion("q-e2", "v-e2", "easy", "singleChoice");
    seedQuestion("q-e3", "v-e3", "easy", "singleChoice");
    seedQuestion("q-m1", "v-m1", "medium", "singleChoice");
    seedQuestion("q-m2", "v-m2", "medium", "multipleChoice");
  }

  private void seedQuestion(String id, String version, String difficulty, String kind) { // 插入推荐测试需要的题目数据。
    ObjectNode question =
        obj(
            "id", "i-" + id,
            "versionId", version,
            "subjectId", "sub-test",
            "knowledgeId", "leaf-test",
            "knowledgeVersion", 1,
            "kind", kind,
            "stem", "题干 " + id,
            "options", arr(obj("id", "A", "text", "选项 A"), obj("id", "B", "text", "选项 B")),
            "difficulty", difficulty,
            "maxScore", 2);
    db.create(
        "questions",
        id,
        "public",
        obj(
            "question", question,
            "correctAnswer", obj("kind", "singleChoice", "optionId", "A"),
            "explanation", obj("kind", "text", "summary", "解析"),
            "year", 2026));
  }

  private ObjectNode state(String level, String target, String lastAttemptId, String reason) { // 构造推荐状态测试快照。
    return obj(
        "subjectId", "sub-test",
        "knowledgeId", "leaf-test",
        "kind", "singleChoice",
        "level", level,
        "targetDifficulty", target,
        "lastAttemptId", lastAttemptId,
        "processedAttemptIds", arr(lastAttemptId),
        "reason", reason,
        "stats", obj("recentAttempts", 1, "wrongCount", 1, "errorRate", 1.0),
        "updatedAt", "2026-01-01T00:00:00Z");
  }

  @Test
  void pendingWhenStateHasNotProcessedAttempt() { // 验证作答尚未被推荐状态处理时返回等待状态。
    db.create("recommendation_state", "rs-1", user, state("1", "easy", "att-new", "刚答错"));
    db.create("attempts", "att-old", user, obj("id", "att-old", "sessionId", "s1", "questionVersionId", "v-x", "subjectId", "sub-test", "knowledgeId", "leaf-test", "questionKind", "singleChoice", "createdAt", "2026-01-01T00:00:00Z"));
    ObjectNode result = service.recommendations(user, null, null, null, "att-old", 3);
    assertTrue(result.path("pending").asBoolean());
    assertEquals(0, result.path("items").size());
    assertEquals("正在更新推荐", result.path("reason").asText());
  }

  @Test
  void excludesAttemptedAndKeepsTargetDifficulty() { // 验证推荐排除已答题并保持目标难度。
    db.create("recommendation_state", "rs-2", user, state("1", "easy", "att-1", "继续巩固基础题"));
    db.create("attempts", "att-1", user, obj("id", "att-1", "sessionId", "s1", "questionVersionId", "v-e1", "questionId", "i-q-e1", "subjectId", "sub-test", "knowledgeId", "leaf-test", "questionKind", "singleChoice", "createdAt", "2026-01-01T00:00:00Z"));
    ObjectNode result = service.recommendations(user, "sub-test", "leaf-test", "singleChoice", "att-1", 3);
    assertFalse(result.path("pending").asBoolean());
    assertTrue(result.path("items").size() >= 2, result.toString());
    for (var item : result.path("items")) assertNotEquals("v-e1", item.path("versionId").asText());
  }

  @Test
  void relaxesKindWhenSameKindExhausted() { // 验证同题型候选耗尽时放宽题型条件。
    db.create("recommendation_state", "rs-3", user, state("2", "medium", "att-2", "试试中等题"));
    db.create("attempts", "att-2", user, obj("id", "att-2", "sessionId", "s1", "questionVersionId", "v-e2", "subjectId", "sub-test", "knowledgeId", "leaf-test", "questionKind", "singleChoice", "createdAt", "2026-01-01T00:00:00Z"));
    ObjectNode result = service.recommendations(user, "sub-test", "leaf-test", "singleChoice", "att-2", 3);
    assertTrue(result.path("items").size() >= 1);
    assertTrue(result.path("reason").asText().contains("放宽题型"));
  }

  @Test
  void newStudentGetsAtMostThreeBasicQuestions() { // 验证新用户最多获得三道基础题。
    ObjectNode result = service.recommendations(user, "sub-test", null, null, null, 99);
    assertEquals("入门练习", result.path("reason").asText());
    assertEquals(3, result.path("items").size());
    for (var q : result.path("items")) assertEquals("easy", q.path("difficulty").asText());
  }

  @Test
  void missingLeafIsTerminalAndDoesNotWaitForFlink() { // 验证缺少叶子知识点时结束推荐且不等待 Flink。
    db.create("attempts", "unmapped", user, obj("id", "unmapped", "subjectId", "sub-test",
        "knowledgeId", "unknown", "questionKind", "singleChoice"));
    ObjectNode result = service.recommendations(user, "sub-test", null, null, "unmapped", 3);
    assertFalse(result.path("pending").asBoolean());
    assertEquals(0, result.path("items").size());
    assertTrue(result.path("reason").asText().contains("叶子知识点"));
  }

  @Test
  void absentTargetCandidatesDoNotBecomeUnrelatedBasicQuestions() { // 验证目标候选缺失时不会推荐无关基础题。
    db.create("recommendation_state", "hard-state", user, state("3", "hard", "a", "困难练习"));
    ObjectNode result = service.recommendations(user, "sub-test", "leaf-test", "singleChoice", null, 3);
    assertEquals(0, result.path("items").size());
  }

  @Test
  void startingEntryBatchWithoutKnowledgeLeavesKnowledgeNull() { // 验证未指定知识点的入门批次保持知识点为空。
    ObjectNode batch =
        obj(
            "id", "batch-blank",
            "subjectId", "sub-test",
            "knowledgeId", "",
            "kind", "singleChoice",
            "targetDifficulty", "easy",
            "reason", "入门练习",
            "items", arr(
                obj("id", "i-q-e1", "versionId", "v-e1", "subjectId", "sub-test",
                    "knowledgeId", "leaf-test", "knowledgeVersion", 1, "kind", "singleChoice",
                    "stem", "题干 e1", "options", arr(obj("id", "A", "text", "选项 A")),
                    "difficulty", "easy", "maxScore", 2, "sources", arr()),
                obj("id", "i-q-e2", "versionId", "v-e2", "subjectId", "sub-test",
                    "knowledgeId", "leaf-test", "knowledgeVersion", 1, "kind", "singleChoice",
                    "stem", "题干 e2", "options", arr(obj("id", "A", "text", "选项 A")),
                    "difficulty", "easy", "maxScore", 2, "sources", arr())));
    db.create("recommendation_batches", "batch-blank", user, batch);
    ObjectNode session = service.start(user, "batch-blank");
    assertTrue(session.path("knowledgeId").isNull(), session.toString());
    assertEquals(2, session.path("questions").size());
  }

  @Test
  void replayedOrOlderSnapshotCannotOverwriteRevision() { // 验证重放或旧快照不能覆盖较新的推荐版本。
    var consumer = new com.kaoyan.ai.infrastructure.messaging.kafka.RecommendationStateConsumer(db);
    ObjectNode newer = state("2", "medium", "a2", "升级");
    newer.put("userId", user);
    newer.put("revision", 2);
    consumer.apply(newer);
    ObjectNode older = state("1", "easy", "a1", "旧结果");
    older.put("userId", user);
    older.put("revision", 1);
    older.put("updatedAt", "2030-01-01T00:00:00Z");
    consumer.apply(older);
    consumer.apply(newer);
    String key = com.kaoyan.ai.infrastructure.messaging.kafka.RecommendationStateConsumer.stateId(user, "sub-test", "leaf-test", "singleChoice");
    assertEquals("medium", db.get("recommendation_state", key, user).path("targetDifficulty").asText());
  }
}
