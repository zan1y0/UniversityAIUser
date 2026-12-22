package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.MAPPER;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 校验真题库配置本身：科目覆盖、章节定位、选项与答案、讲解要素，避免启动后写入悬空或残缺题目。 */
class ProfessionalQuestionBankTests {
  private static JsonNode resource(String path) {
    try (InputStream input = ProfessionalQuestionBankTests.class.getResourceAsStream(path)) {
      assertNotNull(input, "缺少资源 " + path);
      return MAPPER.readTree(input);
    } catch (java.io.IOException error) {
      throw new IllegalStateException(error);
    }
  }

  private final JsonNode categories = resource("/catalog/professional-categories.json");
  private final JsonNode bank = resource("/catalog/professional-questions.json");

  @Test void everyCurriculumSubjectHasAtLeastTwentyQuestions() {
    List<String> insufficient = new ArrayList<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        if (bank.path("questions").path(key).size() < 20) insufficient.add(key);
      }
    assertTrue(insufficient.isEmpty(), "题目不足 20 道的科目：" + insufficient);
  }

  @Test void everySubjectQuestionHasAValidDifficultyAndCoversAllLevels() {
    List<String> problems = new ArrayList<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        java.util.Set<String> levels = new java.util.HashSet<>();
        for (JsonNode question : bank.path("questions").path(key)) {
          String difficulty = question.path("difficulty").asText();
          if (!java.util.Set.of("easy", "medium", "hard").contains(difficulty))
            problems.add(key + " 难度标记无效：" + difficulty);
          levels.add(difficulty);
        }
        if (levels.size() < 3) problems.add(key + " 未覆盖全部难度");
      }
    assertTrue(problems.isEmpty(), "难度配置问题：" + problems);
  }

  @Test void questionsLocateExistingKnowledgeTopicsAndKeepAnswerInOptions() {
    List<String> problems = new ArrayList<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        int index = 0;
        for (JsonNode question : bank.path("questions").path(key)) {
          String label = key + "#" + index++;
          JsonNode chapter = subject.path("chapters").path(question.path("chapter").asInt(-1));
          if (chapter.isMissingNode() || chapter.isNull()) {
            problems.add(label + " 章节越界");
            continue;
          }
          JsonNode topic = chapter.path("topics").path(question.path("topic").asInt(-1));
          if (topic.isMissingNode() || topic.isNull()) problems.add(label + " 知识点越界");
          JsonNode options = question.path("options");
          if (options.size() != 4) problems.add(label + " 选项数不是 4");
          String answer = question.path("answer").asText();
          boolean matched = false;
          for (JsonNode option : options) if (option.path("id").asText().equals(answer)) matched = true;
          if (!matched) problems.add(label + " 答案不在选项中");
          if (question.path("stem").asText().isBlank()) problems.add(label + " 题干为空");
          JsonNode explanation = question.path("explanation");
          if (explanation.path("summary").asText().isBlank()) problems.add(label + " 讲解摘要为空");
          if (explanation.path("steps").isEmpty()) problems.add(label + " 讲解步骤为空");
        }
      }
    assertTrue(problems.isEmpty(), "真题配置问题：" + problems);
  }

  @Test void noCurriculumSubjectHasAnEmptyQuestionListOrUnconfiguredQuestionGroup() {
    List<String> empty = new ArrayList<>();
    java.util.Set<String> configured = new java.util.HashSet<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        configured.add(key);
        if (!bank.path("questions").has(key)) empty.add(key);
      }
    assertTrue(empty.isEmpty(), "缺少题目分组的科目：" + empty);
    List<String> unconfigured = new ArrayList<>();
    bank.path("questions").fieldNames().forEachRemaining(key -> {
      if (!configured.contains(key)) unconfigured.add(key);
    });
    assertTrue(unconfigured.isEmpty(), "题库包含已移出当前考试范围的科目：" + unconfigured);
  }
}