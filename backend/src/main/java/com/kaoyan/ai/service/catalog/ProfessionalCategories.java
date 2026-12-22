package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.MAPPER;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** 专业类别与共享知识大纲的唯一配置源。学校、招生年份不参与分类。 */
public final class ProfessionalCategories {
  private static final JsonNode DATA = load();
  private static final Pattern CODE = Pattern.compile("^\\s*(\\d{2,6}(?:[A-Za-z]\\d)?)");
  private ProfessionalCategories() {}

  private static JsonNode load() {
    try (InputStream input = ProfessionalCategories.class.getResourceAsStream("/catalog/professional-categories.json")) {
      if (input == null) throw new IllegalStateException("缺少专业类别知识大纲");
      return MAPPER.readTree(input);
    } catch (java.io.IOException error) { throw new IllegalStateException("专业类别知识大纲无法读取", error); }
  }

  public static JsonNode definitions() { return DATA.deepCopy(); }

  public static String classify(JsonNode program) {
    String code = extractCode(program.path("majorCode").asText(""));
    if (code.isBlank()) code = extractCode(program.path("programName").asText(""));
    String name = program.path("major").asText("");
    if (name.isBlank()) name = program.path("programName").asText("").split("·", 2)[0];
    name = name.trim().toLowerCase(Locale.ROOT);
    for (JsonNode rule : DATA.path("majorNameRules")) {
      if (!name.contains(rule.path("keyword").asText("").toLowerCase(Locale.ROOT))) continue;
      if (rule.path("codes").isArray() && !matchesAny(code, rule.path("codes"))) continue;
      return rule.path("category").asText();
    }
    if (!code.isBlank()) {
      String matchedKey = "";
      String matchedPrefix = "";
      for (JsonNode category : DATA.path("categories"))
        for (JsonNode prefix : category.path("codePrefixes")) {
          String value = prefix.asText();
          if (code.startsWith(value) && value.length() > matchedPrefix.length()) {
            matchedPrefix = value;
            matchedKey = category.path("key").asText();
          }
        }
      if (!matchedKey.isBlank()) return matchedKey;
    }
    for (JsonNode category : DATA.path("categories"))
      for (JsonNode keyword : category.path("keywords"))
        if (name.contains(keyword.asText().toLowerCase(Locale.ROOT))) return category.path("key").asText();
    return "";
  }

  private static String extractCode(String raw) {
    var match = CODE.matcher(raw);
    return match.find() ? match.group(1).toUpperCase(Locale.ROOT) : "";
  }

  private static boolean matchesAny(String code, JsonNode prefixes) {
    for (JsonNode prefix : prefixes) if (code.startsWith(prefix.asText())) return true;
    return false;
  }

  public static String stableId(String key) {
    return UUID.nameUUIDFromBytes(("shared-professional:" + key).getBytes(StandardCharsets.UTF_8)).toString();
  }

  /** 当前大纲中该类别包含的共享科目标识；旧版本已移除的科目不再参与展示和组卷。 */
  public static java.util.Set<String> subjectIds(String discipline) {
    java.util.Set<String> ids = new java.util.LinkedHashSet<>();
    for (JsonNode category : DATA.path("categories"))
      if (category.path("key").asText().equals(discipline))
        for (JsonNode subject : category.path("subjects"))
          ids.add(stableId(discipline + ":" + subject.path("key").asText()));
    return ids;
  }
}
