/**
 * 文件说明：推荐规则的纯函数实现，便于对重复、迟到、连对升级、答错降级等边界做确定性单测。
 */
package com.kaoyan.ai.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 无 Flink 运行时依赖的规则引擎：输入历史状态与一条答题事件，输出新的状态快照。 */
public final class RecommendationRules {
  public static final ObjectMapper MAPPER = new ObjectMapper();

  private RecommendationRules() {}

  /**
   * 处理一条答题事件。
   *
   * @return 新状态快照；重复 attemptId 返回 null，迟到事件按发生时间重新计算
   */
  public record Settings(int recentCount, int upgradeCount, int minimumSamples, double weakRate)
      implements java.io.Serializable {
    public Settings {
      if (recentCount < 1 || upgradeCount < 1 || minimumSamples < 1 || minimumSamples > recentCount
          || !Double.isFinite(weakRate) || weakRate < 0 || weakRate > 1)
        throw new IllegalArgumentException("无效推荐规则配置");
    }
  }

  public static ObjectNode apply(ObjectNode history, JsonNode event) {
    return apply(history, event, new Settings(5, 3, 3, 0.6));
  }

  public static ObjectNode apply(ObjectNode history, JsonNode event, Settings settings) {
    String attemptId = event.path("attemptId").asText("");
    String ts = event.path("timestamp").asText("");
    if (attemptId.isBlank() || !event.path("correct").isBoolean()) return null;
    Instant.parse(ts);
    ObjectNode next = history.deepCopy();
    ArrayNode attempts = next.withArray("attempts");
    for (JsonNode old : attempts) if (attemptId.equals(old.path("aid").asText())) return null;
    ObjectNode item = MAPPER.createObjectNode();
    item.put("aid", attemptId);
    item.put("vid", event.path("questionId").asText(event.path("itemId").asText("")));
    item.put("correct", event.path("correct").asBoolean());
    item.put("kind", event.path("kind").asText(""));
    item.put("difficulty", normalized(event.path("difficulty").asText("")));
    item.put("independent", !event.path("viewedExplanation").asBoolean(false)
        && event.path("independent").asBoolean(true));
    item.put("source", event.path("source").asText(""));
    item.put("ts", ts);
    attempts.add(item);
    List<JsonNode> ordered = new ArrayList<>();
    attempts.forEach(ordered::add);
    ordered.sort(Comparator.comparing((JsonNode n) -> Instant.parse(n.path("ts").asText()))
        .thenComparing(n -> n.path("aid").asText()));
    ArrayNode kept = MAPPER.createArrayNode();
    ordered.forEach(kept::add);
    next.set("attempts", kept);

    // 从全部已去重事实按发生时间重算，迟到事件与恢复重放具有相同结果。
    // 等级按题型隔离；近期错误率按学生、科目、叶子聚合。
    String kind = event.path("kind").asText();
    int level = 0;
    boolean basicPassed = false;
    boolean upgraded = false;
    boolean correct = true;
    String difficulty = "easy";
    Set<String> streakQuestions = new LinkedHashSet<>();
    String latestKindAttempt = "";
    for (JsonNode row : ordered) {
      if (!kind.equals(row.path("kind").asText())) continue;
      difficulty = row.path("difficulty").asText();
      if (level == 0) level = grade(difficulty);
      correct = row.path("correct").asBoolean();
      upgraded = false;
      String question = row.path("vid").asText();
      if (!correct) {
        streakQuestions.clear();
        level = Math.max(1, Math.min(level, grade(difficulty) - 1));
      } else if (!row.path("independent").asBoolean()) {
        streakQuestions.clear();
      } else if (grade(difficulty) == level && !question.isBlank()) {
        streakQuestions.add(question);
        if (streakQuestions.size() >= settings.upgradeCount()) {
          if (level < 3) {
            level++;
            basicPassed = true;
            upgraded = true;
          }
          streakQuestions.clear();
        }
      }
      latestKindAttempt = row.path("aid").asText();
    }
    int streak = streakQuestions.size();
    level = Math.max(1, level);
    JsonNode latest = ordered.get(ordered.size() - 1);
    String latestTs = latest.path("ts").asText();
    next.put("level", level);
    next.put("basicPassed", basicPassed);
    next.put("streak", streak);
    next.put("lastTs", latestTs);
    next.put("kind", kind);
    next.put("lastAttemptId", latestKindAttempt);
    next.put("updatedAt", latestTs);
    next.put("revision", ordered.size());

    List<JsonNode> recent = ordered.subList(Math.max(0, ordered.size() - settings.recentCount()), ordered.size());
    int wrong = 0;
    String lastWrongAt = null;
    int totalWrong = 0;
    for (JsonNode n : ordered) if (!n.path("correct").asBoolean()) {
      totalWrong++;
      lastWrongAt = n.path("ts").asText();
    }
    for (JsonNode n : recent) if (!n.path("correct").asBoolean()) wrong++;
    double errorRate = (double) wrong / recent.size();
    ObjectNode stats = MAPPER.createObjectNode();
    stats.put("recentAttempts", recent.size());
    stats.put("wrongCount", wrong);
    stats.put("errorRate", errorRate);
    stats.put("totalAttempts", ordered.size());
    stats.put("totalWrong", totalWrong);
    stats.put("priority", (totalWrong + 1.0) / (ordered.size() + 2.0));
    stats.put("consecutiveDistinctCorrect", streak);
    if (lastWrongAt == null) stats.putNull("lastWrongAt");
    else stats.put("lastWrongAt", lastWrongAt);
    stats.put("distinctQuestions", distinct(ordered));
    stats.put("sampleSufficient", recent.size() >= settings.minimumSamples());
    stats.put("persistentWeakness", recent.size() >= settings.minimumSamples() && errorRate >= settings.weakRate());

    String target = difficulty(level);
    String trigger;
    String reason;
    if (!correct) {
      trigger = "IMMEDIATE_PRACTICE";
      reason = level == 1 ? "刚才这类题答错，先练一道基础题" : "刚才这类题答错，先巩固同类中等题";
    } else if (upgraded) {
      trigger = "LEVEL_UP";
      reason = level == 2 ? "基础层已达标，已连续独立答对 " + settings.upgradeCount() + " 道基础题，试试中等题"
          : "已连续独立答对 " + settings.upgradeCount() + " 道中等题，试试困难题";
    } else if (recent.size() >= settings.minimumSamples() && errorRate >= settings.weakRate()) {
      trigger = "PERSISTENT_WEAKNESS";
      reason = "最近 " + recent.size() + " 道该知识点题目错了 " + wrong + " 道，继续巩固当前难度";
    } else {
      trigger = "KEEP_PRACTICING";
      reason = level == 1 ? "继续巩固基础题，稳定后再提升难度" : "保持当前难度，继续练习同类题";
    }

    ObjectNode result = MAPPER.createObjectNode();
    result.setAll(next);
    result.put("userId", event.path("userId").asText(""));
    result.put("subjectId", event.path("subjectId").asText(""));
    result.put("knowledgeId", event.path("knowledgeId").asText(""));
    result.put("kind", kind);
    result.put("level", level);
    result.put("targetDifficulty", target);
    result.put("basicPassed", basicPassed);
    result.put("trigger", trigger);
    result.put("reason", reason);
    result.put("lastAttemptId", latestKindAttempt);
    result.put("updatedAt", latestTs);
    result.set("stats", stats);
    ArrayNode processed = MAPPER.createArrayNode();
    Set<String> ids = new LinkedHashSet<>();
    for (int i = ordered.size() - 1; i >= 0; i--)
      ids.add(ordered.get(i).path("aid").asText(""));
    for (String id : ids) processed.add(id);
    result.set("processedAttemptIds", processed);
    result.put("flinkProcessedAt", Instant.now().toString());
    return result;
  }

  private static int distinct(List<JsonNode> ordered) {
    Set<String> ids = new LinkedHashSet<>();
    for (JsonNode n : ordered) ids.add(n.path("vid").asText(""));
    return ids.size();
  }

  static int grade(String difficulty) {
    return switch (difficulty) {
      case "medium", "中等" -> 2;
      case "hard", "困难" -> 3;
      default -> 1;
    };
  }

  static String normalized(String difficulty) {
    return switch (difficulty) {
      case "简单" -> "easy";
      case "中等" -> "medium";
      case "困难" -> "hard";
      default -> difficulty;
    };
  }

  static String difficulty(int level) {
    return switch (level) {
      case 2 -> "medium";
      case 3 -> "hard";
      default -> "easy";
    };
  }
}
