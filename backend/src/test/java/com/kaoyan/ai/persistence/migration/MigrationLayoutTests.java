/**
 * 文件说明：数据库迁移布局测试，验证共享 Java 迁移的执行次数及历史包名兼容性。
 */
package com.kaoyan.ai.persistence.migration;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 验证合并后的 Java 迁移入口可用于新库，并兼容已经执行过旧包迁移的历史记录。 */
class MigrationLayoutTests {
  private Flyway flyway(DriverManagerDataSource source) { // 创建迁移测试使用的 Flyway 实例。
    return Flyway.configure().dataSource(source)
        .locations("classpath:db/migration/h2", "classpath:com/kaoyan/ai/persistence/migration")
        .load();
  }

  @Test
  void sharedJavaMigrationsRunOnceAndAcceptHistoricalPackageNames() { // 验证共享 Java 迁移仅执行一次且兼容历史包名。
    var source = new DriverManagerDataSource("jdbc:h2:mem:layout-" + UUID.randomUUID()
        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    var migrations = flyway(source);
    migrations.migrate();
    var jdbc = new JdbcTemplate(source);
    for (String version : new String[] {"8", "12"}) {
      assertEquals(1, jdbc.queryForObject(
          "SELECT COUNT(*) FROM flyway_schema_history WHERE version=? AND success=TRUE",
          Integer.class, version));
    }
    assertNotNull(jdbc.queryForObject("SELECT COUNT(*) FROM programs", Integer.class));
    jdbc.update("UPDATE flyway_schema_history SET script=? WHERE version='8'",
        "db.migration.h2.V8__normalize_2026_catalog_programs");
    jdbc.update("UPDATE flyway_schema_history SET script=? WHERE version='12'",
        "db.migration.h2.V12__backfill_teaching_notices");
    var upgraded = flyway(source);
    assertTrue(upgraded.validateWithResult().validationSuccessful);
    assertEquals(0, upgraded.migrate().migrationsExecuted);
  }
}
