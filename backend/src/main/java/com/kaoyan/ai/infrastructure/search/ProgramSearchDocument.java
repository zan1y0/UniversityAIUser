/**
 * 文件说明：把数据库 program payload 转为搜索索引文档，保留原始文档并提取可检索字段。
 */
package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.Jsons;

/**
 * 索引文档构造。字段提取只读取实际存在的 payload 字段，缺失字段不写入，避免制造空值。
 */
public final class ProgramSearchDocument {
  private ProgramSearchDocument() { // 限制工具类实例化。
  }

  /**
   * 构造索引文档。
   *
   * @param id 稳定业务 ID
   * @param program 原始 program JSON
   * @return 含 program 与检索字段的文档
   */
  public static ObjectNode build(String id, JsonNode program) { // 构造索引文档。
    ObjectNode doc = Jsons.MAPPER.createObjectNode();
    doc.put("programId", id);
    text(doc, "schoolName", program, "schoolName");
    text(doc, "programName", program, "programName");
    text(doc, "major", program, "major");
    // 线上 payload 用 department/directions/majorCode，旧数据可能用 college/researchDirection/programCode。
    text(doc, "college", firstText(program, "college", "department"));
    text(doc, "researchDirection", firstText(program, "researchDirection", "directions"));
    text(doc, "programCode", firstText(program, "programCode", "majorCode"));
    text(doc, "snapshotId", program, "snapshotId");
    text(doc, "region", program, "region");
    text(doc, "difficulty", program, "difficulty");
    integer(doc, "year", program, "year");
    integer(doc, "enrollment", program, "enrollment");
    number(doc, "scoreLine", program, "scoreLine");
    number(doc, "admissionRatio", program, "admissionRatio");
    doc.set("program", program.deepCopy());
    return doc;
  }

  private static void text(ObjectNode doc, String field, JsonNode program, String source) { // 从专业数据读取文本字段并填入搜索文档。
    text(doc, field, firstText(program, source));
  }

  private static void text(ObjectNode doc, String field, String value) { // 从专业数据读取文本字段并填入搜索文档。
    if (value != null) doc.put(field, value);
  }

  private static String firstText(JsonNode program, String... sources) { // 按优先顺序读取首个可用文本字段。
    for (String source : sources) {
      JsonNode value = program.path(source);
      if (value.isTextual() && !value.asText().isBlank()) return value.asText();
    }
    return null;
  }

  private static void integer(ObjectNode doc, String field, JsonNode program, String source) { // 从专业数据读取整数并填入搜索文档。
    JsonNode value = program.path(source);
    if (value.isIntegralNumber()) doc.put(field, value.asLong());
  }

  private static void number(ObjectNode doc, String field, JsonNode program, String source) { // 从专业数据读取数值并填入搜索文档。
    JsonNode value = program.path(source);
    if (value.isNumber()) doc.put(field, value.asDouble());
  }
}
