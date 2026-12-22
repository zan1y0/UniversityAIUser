package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.*;

/**
 * CatalogService 的业务服务契约，实现位于 impl 包。
 */
public interface CatalogService {

  List<ObjectNode> records(String table);

  ObjectNode program(String id);

  List<ObjectNode> disciplineSubjects(String discipline);

  void rememberPointNote(String knowledgeId, String type, String content);

  String pointNote(String knowledgeId, String type);

  ObjectNode subject(String id);

  ObjectNode knowledge(String id);

  ObjectNode questionVersion(String id);

  ObjectNode displayQuestion(JsonNode stored);

  public static JsonNode difficultyGrade(String text) { // 把中英文难度文本转换为 easy、medium 或 hard，无法识别时返回 null。
      return switch (text.strip().toLowerCase(Locale.ROOT)) {
        case "easy", "简单" -> MAPPER.valueToTree("easy");
        case "medium", "中等" -> MAPPER.valueToTree("medium");
        case "hard", "困难" -> MAPPER.valueToTree("hard");
        default -> null;
      };
    }

  boolean isLeafKnowledge(String subject, String knowledge);

  List<ObjectNode> questions(String subject, String knowledge, String difficulty);

  ObjectNode facts(String id, int year);

  JsonNode execute(String op, DomainContext c);

  ObjectNode publicTree(ObjectNode t);

  List<ObjectNode> learningNodes(JsonNode tree);
}
