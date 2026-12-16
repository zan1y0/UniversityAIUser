package com.kaoyan.ai.converter.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.search.dto.GlobalSearchDocument;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/** 五类业务显式映射；不会复制 questions 外层的评分答案及其他用户数据。 */
public final class GlobalSearchConverter {
  public static final Set<String> TABLES = Set.of("programs", "questions", "subjects", "knowledge_trees", "notices");
  private GlobalSearchConverter() {}
  public static String schoolId(String name) {
    return UUID.nameUUIDFromBytes(("school:" + Normalizer.normalize(name.strip(), Normalizer.Form.NFKC)).getBytes(StandardCharsets.UTF_8)).toString();
  }
  public static boolean published(JsonNode value) {
    if (value.has("published") && !value.path("published").asBoolean()) return false;
    String status = value.path("status").asText("published");
    String visibility = value.path("visibility").asText("public");
    return (status.equalsIgnoreCase("published") || status.equalsIgnoreCase("active")) && visibility.equalsIgnoreCase("public");
  }
  public static GlobalSearchDocument convert(String table, String id, JsonNode value, String updatedAt) {
    if (!TABLES.contains(table) || !published(value)) return null;
    SearchBizType type;
    String title, content, parent = null, code = "";
    switch (table) {
      case "questions" -> {
        JsonNode question = value.path("question");
        if (!question.isObject() || !published(question)) return null;
        type = SearchBizType.QUESTION;
        title = text(question, "title", "stem", "content");
        content = text(question, "stem", "content");
        parent = question.path("subjectId").asText(null);
      }
      case "subjects", "knowledge_trees" -> {
        type = SearchBizType.COURSE;
        title = text(value, "name", "title", "category");
        if (title.isBlank()) title = "课程知识体系";
        var names = new ArrayList<String>();
        for (JsonNode node : value.path("nodes")) names.add(node.path("name").asText());
        content = text(value, "description", "content") + " " + String.join(" ", names);
        parent = value.path("subjectId").asText(value.path("programId").asText(null));
      }
      case "notices" -> {
        type = SearchBizType.ARTICLE;
        title = value.path("title").asText();
        content = value.path("content").asText();
        parent = value.path("programId").asText(null);
      }
      case "programs" -> {
        type = SearchBizType.MAJOR;
        title = value.path("schoolName").asText() + " · " + value.path("programName").asText(value.path("major").asText());
        parent = schoolId(value.path("schoolName").asText());
        code = value.path("programCode").asText(value.path("majorCode").asText());
        content = String.join(" ", text(value, "major"), text(value, "college", "department"),
            text(value, "researchDirection", "directions"), text(value, "examSubjects"), text(value, "region"));
      }
      default -> throw new IllegalArgumentException("未知来源表");
    }
    return document(type, id, parent, table, title, content, code, updatedAt);
  }
  public static GlobalSearchDocument school(String name, String content, String updatedAt) {
    return document(SearchBizType.SCHOOL, schoolId(name), null, "schools", name, content, "", updatedAt);
  }
  private static GlobalSearchDocument document(SearchBizType type, String id, String parent, String source,
      String title, String content, String code, String timestamp) {
    String safeTime;
    try { safeTime = Instant.parse(timestamp).toString(); }
    catch (RuntimeException error) { throw new IllegalArgumentException("索引更新时间非法", error); }
    String plain = content.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").strip();
    String summary = plain.substring(0, Math.min(240, plain.length()));
    return new GlobalSearchDocument(type + ":" + source + ":" + id, type, id, parent, source,
        title, summary, plain, SearchVocabulary.expand(title + " " + plain), List.of(type.name()), code,
        "PUBLISHED", "PUBLIC", "public", safeTime);
  }
  private static String text(JsonNode node, String... fields) {
    for (String field : fields) if (node.path(field).isTextual() && !node.path(field).asText().isBlank()) return node.path(field).asText();
    return "";
  }
}
