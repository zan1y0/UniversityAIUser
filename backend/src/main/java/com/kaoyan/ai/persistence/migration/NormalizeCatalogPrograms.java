/**
 * 文件说明：院校专业目录规范化迁移，将原始导入证据与可查询 Program 聚合字段分开保存。
 */
package com.kaoyan.ai.persistence.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Preserve the imported directory and put only Program fields in the queryable aggregate.
 * 院校专业目录规范化迁移，将原始导入证据与可查询 Program 聚合字段分开保存。
 */
public abstract class NormalizeCatalogPrograms extends BaseJavaMigration {
  private static final List<String> PROGRAM_FIELDS =
      List.of("id", "schoolName", "programName", "major", "region", "year", "difficulty",
          "scoreLine", "enrollment", "admissionRatio", "sources", "snapshotId");

  /**
   * 目录规范化迁移中的单条变更数据，连接原始证据与目标聚合记录。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param stored 持久化题目或业务记录
   * @param original 原始导入证据或修改前数据
   * @param normalized 调用方传入的 {@code normalized}（类型 {@code String}），参与本方法说明的处理流程
   */
  private record Change(String id, String stored, String original, String normalized) {}

  /**
   * 在 Flyway 提供的数据库连接上执行当前版本的数据迁移，保持迁移中的关联关系。
   *
   * @param context 执行环境或领域请求上下文
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Override
  public void migrate(Context context) throws Exception { // 在 Flyway 提供的数据库连接上执行当前版本的数据迁移，保持迁移中的关联关系。
    Connection db = context.getConnection();
    boolean h2 = db.getMetaData().getDatabaseProductName().equals("H2");
    ObjectMapper json = new ObjectMapper();
    List<Change> changes = new ArrayList<>();
    try (var statement = db.prepareStatement("SELECT id, payload FROM programs WHERE owner_id = 'public'");
        var rows = statement.executeQuery()) {
      while (rows.next()) {
        String stored = rows.getString("payload");
        if (!stored.contains("\"systemTier\":")) continue;
        // The older import SQL doubled backslashes for MySQL. H2 stored them literally.
        String original = h2 ? stored.replace("\\\\", "\\") : stored;
        JsonNode program = json.readTree(original);
        if (program.path("year").asInt() != 2026 || !program.has("systemTier")) continue;

        String id = rows.getString("id");
        ObjectNode normalized = json.createObjectNode();
        for (String field : PROGRAM_FIELDS) {
          if (!program.has(field)) throw new SQLException("Missing Program field " + field + " for " + id);
          normalized.set(field, program.get(field));
        }
        normalized.put("difficulty", switch (program.path("difficulty").asText()) {
          case "top", "high", "hard" -> "hard";
          case "medium" -> "medium";
          case "low", "easy" -> "easy";
          default -> throw new SQLException("Unknown Program difficulty for " + id);
        });
        changes.add(new Change(id, stored, original, normalized.toString()));
      }
    }

    try (var ddl = db.createStatement()) {
      ddl.execute("""
          CREATE TABLE IF NOT EXISTS program_catalog_archive (
            program_id VARCHAR(100) PRIMARY KEY,
            original_payload LONGTEXT NOT NULL
          )
          """);
    }
    // MySQL commits DDL implicitly; keep the archive inserts and program updates in one transaction.
    boolean ownTransaction = db.getAutoCommit();
    if (ownTransaction) db.setAutoCommit(false);
    try (var archive = db.prepareStatement(
            "INSERT INTO program_catalog_archive (program_id, original_payload) VALUES (?, ?)");
        var update = db.prepareStatement(
            "UPDATE programs SET payload = ? WHERE id = ? AND owner_id = 'public' AND payload = ?")) {
      for (Change change : changes) {
        archive.setString(1, change.id());
        archive.setString(2, change.original());
        archive.executeUpdate();
        update.setString(1, change.normalized());
        update.setString(2, change.id());
        update.setString(3, change.stored());
        if (update.executeUpdate() != 1) throw new SQLException("Program changed during migration: " + change.id());
      }
      if (ownTransaction) db.commit();
    } catch (SQLException ex) {
      if (ownTransaction) db.rollback();
      throw ex;
    } finally {
      if (ownTransaction) db.setAutoCommit(true);
    }
  }
}
