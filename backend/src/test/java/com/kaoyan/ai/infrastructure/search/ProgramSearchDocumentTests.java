/**
 * 文件说明：校验索引文档抽取字段与原始 payload 的映射，覆盖线上 department/directions/majorCode 命名。
 */
package com.kaoyan.ai.infrastructure.search;

import com.kaoyan.ai.converter.catalog.ProgramSearchDocument;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import org.junit.jupiter.api.Test;

class ProgramSearchDocumentTests {

  @Test
  void buildsSearchableFieldsFromCurrentPayloadNames() { // 验证按当前专业载荷字段生成可搜索文档。
    JsonNode program =
        Jsons.parse(
            """
            {"id":"p1","schoolName":"东南大学","programName":"085404 计算机技术 · 001 计算机学院",
             "major":"计算机技术","department":"计算机学院","directions":"不区分研究方向",
             "majorCode":"085404","snapshotId":"s1","region":"江苏","difficulty":"high",
             "year":2026,"enrollment":42,"scoreLine":350,"admissionRatio":1.5}
            """);

    ObjectNode document = ProgramSearchDocument.build("p1", program);

    assertEquals("p1", document.path("programId").asText());
    assertEquals("东南大学", document.path("schoolName").asText());
    assertEquals("计算机学院", document.path("college").asText());
    assertEquals("不区分研究方向", document.path("researchDirection").asText());
    assertEquals("085404", document.path("programCode").asText());
    assertEquals(2026, document.path("year").asInt());
    assertEquals(42, document.path("enrollment").asInt());
    assertEquals(350.0, document.path("scoreLine").asDouble());
    assertEquals("东南大学", document.path("program").path("schoolName").asText());
  }

  @Test
  void omitsMissingOrBlankFieldsInsteadOfWritingEmptyValues() { // 验证搜索文档省略缺失或空白字段。
    JsonNode program = Jsons.parse("{\"schoolName\":\" \",\"year\":null,\"major\":\"软件工程\"}");

    ObjectNode document = ProgramSearchDocument.build("p2", program);

    assertFalse(document.has("schoolName"));
    assertFalse(document.has("year"));
    assertFalse(document.has("scoreLine"));
    assertEquals("软件工程", document.path("major").asText());
  }
}
