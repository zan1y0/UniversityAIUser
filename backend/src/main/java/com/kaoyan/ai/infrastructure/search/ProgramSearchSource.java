package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.catalog.ProgramSearchDocument;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/** 全量和增量共用数据库提取，不再让迁移归档丢失搜索字段。 */
public final class ProgramSearchSource {
  public static final String SELECT = "SELECT p.id, p.payload, a.original_payload AS original "
      + "FROM programs p LEFT JOIN program_catalog_archive a ON a.program_id=p.id ";
  private ProgramSearchSource() {}
  public static ObjectNode document(Map<String, Object> row) {
    JsonNode original = row.get("original") == null ? null : Jsons.parse(row.get("original").toString());
    return ProgramSearchDocument.build(row.get("id").toString(), Jsons.parse(row.get("payload").toString()), original);
  }
  public static ObjectNode current(JdbcTemplate jdbc, String id) {
    var rows = jdbc.queryForList(SELECT + "WHERE p.id=? AND p.owner_id='public'", id);
    return rows.isEmpty() ? null : document(rows.get(0));
  }
}
