package com.kaoyan.ai.repository.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.model.search.dto.GlobalSearchDocument;
import java.sql.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 所有 SQL 表名均来自固定白名单；不通过 Redis 读取权限及重建快照。 */
@Repository
public class GlobalSearchSource {
  private final JdbcTemplate jdbc;
  public GlobalSearchSource(JdbcTemplate jdbc) { this.jdbc = jdbc; }
  public record Row(String table, String id, String owner, ObjectNode payload, String updatedAt) {}
  //根据 ES 命中的业务 ID，重新读取数据库数据
  public Row current(String table, String id) {
    if (!GlobalSearchConverter.TABLES.contains(table)) throw new IllegalArgumentException("非法搜索来源");
    var rows = jdbc.query(select(table) + " WHERE p.id=?", (rs, n) -> row(table, rs), id);
    return rows.isEmpty() ? null : rows.get(0);
  }
  public void scan(Connection connection, String table, Consumer<Row> consumer) throws SQLException {
    if (!GlobalSearchConverter.TABLES.contains(table)) throw new IllegalArgumentException("非法搜索来源");
    try (var statement = connection.prepareStatement(select(table) + " WHERE p.owner_id='public' ORDER BY p.id")) {
      statement.setFetchSize(connection.getMetaData().getDatabaseProductName().equals("MySQL") ? Integer.MIN_VALUE : 500);
      try (var rows = statement.executeQuery()) { while (rows.next()) consumer.accept(row(table, rows)); }
    }
  }
  public GlobalSearchDocument document(Row row) {
    return row == null || !row.owner().equals("public") ? null
        : GlobalSearchConverter.convert(row.table(), row.id(), row.payload(), row.updatedAt());
  }
  public ObjectNode detail(String table, String id) {
    Row row = current(table, id);
    if (document(row) == null) throw ApiException.missing();
    return row.payload().deepCopy();
  }
  public void registerSchool(String name) {
    String id = GlobalSearchConverter.schoolId(name);
    if (jdbc.update("UPDATE global_search_schools SET school_name=? WHERE id=?", name, id) == 0) {
      try { jdbc.update("INSERT INTO global_search_schools(id,school_name) VALUES (?,?)", id, name); }
      catch (DuplicateKeyException concurrent) { /* 同名登记是幂等操作。 */ }
    }
  }
  public String schoolName(String id) {
    var rows = jdbc.queryForList("SELECT school_name FROM global_search_schools WHERE id=?", String.class, id);
    if (rows.isEmpty()) throw ApiException.missing();
    return rows.get(0);
  }
  public List<String> schoolNames() {
    return jdbc.queryForList("SELECT school_name FROM global_search_schools",String.class);
  }
  public GlobalSearchDocument school(String name) {
    List<Map<String,Object>> rows;
    boolean mysql = Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> c.getMetaData().getDatabaseProductName().equals("MySQL")));
    if (mysql) rows = jdbc.queryForList("SELECT payload, updated_at FROM programs WHERE owner_id='public' AND catalog_school=?", name);
    else rows = jdbc.queryForList("SELECT payload, updated_at FROM programs WHERE owner_id='public'");
    String latest = null;
    for (var row : rows) {
      JsonNode program = Jsons.parse(row.get("payload").toString());
      if (!name.equals(program.path("schoolName").asText()) || !GlobalSearchConverter.published(program)) continue;
      String time = ((Timestamp) row.get("updated_at")).toInstant().toString();
      if (latest == null || time.compareTo(latest) > 0) latest = time;
    }
    return latest == null ? null : GlobalSearchConverter.school(name, name, latest);
  }
  public ObjectNode schoolDetail(String id, int page) {
    String name = schoolName(id);
    if (school(name) == null) throw ApiException.missing();
    boolean mysql = Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> c.getMetaData().getDatabaseProductName().equals("MySQL")));
    String predicate = mysql ? "p.catalog_school=?" : "p.owner_id='public'";
    var rows = mysql ? jdbc.query(select("programs") + " WHERE p.owner_id='public' AND " + predicate + " ORDER BY p.id LIMIT 20 OFFSET ?", (rs,n) -> row("programs",rs), name, (page-1)*20)
        : jdbc.query(select("programs") + " WHERE " + predicate + " ORDER BY p.id", (rs,n) -> row("programs",rs)).stream()
            .filter(r -> name.equals(r.payload().path("schoolName").asText())).skip((long)(page-1)*20).limit(20).toList();
    return Jsons.obj("id", id, "name", name, "programs", rows.stream().filter(r -> document(r) != null).map(Row::payload).toList(), "page", page);
  }
  private static String select(String table) {
    if (!GlobalSearchConverter.TABLES.contains(table)) throw new IllegalArgumentException("非法搜索来源");
    return table.equals("programs")
        ? "SELECT p.id,p.owner_id,p.payload,p.updated_at,a.original_payload AS original FROM programs p LEFT JOIN program_catalog_archive a ON a.program_id=p.id"
        : "SELECT p.id,p.owner_id,p.payload,p.updated_at FROM " + table + " p";
  }
  private static Row row(String table, ResultSet rs) throws SQLException {
    ObjectNode payload = (ObjectNode) Jsons.parse(rs.getString("payload"));
    if (table.equals("programs")) {
      String original = rs.getString("original");
      if (original != null) {
        ObjectNode merged = (ObjectNode) Jsons.parse(original);
        merged.setAll(payload); payload = merged;
      }
      payload=(ObjectNode)com.kaoyan.ai.converter.catalog.ProgramSearchDocument.build(rs.getString("id"),payload).path("program");
    }
    return new Row(table, rs.getString("id"), rs.getString("owner_id"), payload, rs.getTimestamp("updated_at").toInstant().toString());
  }
}
