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

  @Test void everyCurriculumSubjectHasAtLeastOneQuestion() {
    List<String> missing = new ArrayList<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        if (bank.path("questions").path(key).isEmpty()) missing.add(key);
      }
    assertTrue(missing.isEmpty(), "缺少真题的科目：" + missing);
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

  @Test void eachSubjectKeepsOneQuestionPerKnowledgeTopicAtMost() {
    List<String> duplicates = new ArrayList<>();
    for (JsonNode category : categories.path("categories"))
      for (JsonNode subject : category.path("subjects")) {
        String key = category.path("key").asText() + ":" + subject.path("key").asText();
        List<String> topics = new ArrayList<>();
        for (JsonNode question : bank.path("questions").path(key))
          topics.add(question.path("chapter").asInt() + "/" + question.path("topic").asInt());
        List<String> repeated = topics.stream().filter(t -> topics.indexOf(t) != topics.lastIndexOf(t)).toList();
        if (!repeated.isEmpty()) duplicates.add(key + " 重复知识点 " + repeated);
      }
    assertTrue(duplicates.isEmpty(), "同一知识点挂了两道同型题：" + duplicates);
  }
}