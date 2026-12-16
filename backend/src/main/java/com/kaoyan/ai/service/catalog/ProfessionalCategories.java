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
  private static final Pattern CODE = Pattern.compile("^\\s*(\\d{6})\\b");
  private ProfessionalCategories() {}

  private static JsonNode load() {
    try (InputStream input = ProfessionalCategories.class.getResourceAsStream("/catalog/professional-categories.json")) {
      if (input == null) throw new IllegalStateException("缺少专业类别知识大纲");
      return MAPPER.readTree(input);
    } catch (java.io.IOException error) { throw new IllegalStateException("专业类别知识大纲无法读取", error); }
  }

  public static JsonNode definitions() { return DATA.deepCopy(); }

  public static String classify(JsonNode program) {
    String code = program.path("majorCode").asText("");
    if (code.isBlank()) {
      var match = CODE.matcher(program.path("programName").asText(""));
      if (match.find()) code = match.group(1);
    }
    if (!code.isBlank()) {
      for (JsonNode category : DATA.path("categories"))
        for (JsonNode prefix : category.path("codePrefixes"))
          if (code.startsWith(prefix.asText())) return category.path("key").asText();
    }
    String name = program.path("major").asText("");
    if (name.isBlank()) name = program.path("programName").asText("").split("·", 2)[0];
    name = name.toLowerCase(Locale.ROOT);
    for (JsonNode category : DATA.path("categories"))
      for (JsonNode keyword : category.path("keywords"))
        if (name.contains(keyword.asText().toLowerCase(Locale.ROOT))) return category.path("key").asText();
    return "";
  }

  public static String stableId(String key) {
    return UUID.nameUUIDFromBytes(("shared-professional:" + key).getBytes(StandardCharsets.UTF_8)).toString();
  }
}
