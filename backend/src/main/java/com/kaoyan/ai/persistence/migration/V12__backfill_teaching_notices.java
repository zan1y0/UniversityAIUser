/**
 * 文件说明：H2 与 MySQL 共用的 Flyway V12 Java 迁移入口，调用共享工具回填历史教学通知。
 */
package com.kaoyan.ai.persistence.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * H2 与 MySQL 共用的 Flyway V12 Java 迁移入口，调用共享工具回填历史教学通知。
 */
public class V12__backfill_teaching_notices extends BaseJavaMigration {
  /**
   * 在 Flyway 提供的数据库连接上执行当前版本的数据迁移，保持迁移中的关联关系。
   *
   * @param context 执行环境或领域请求上下文
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Override
  public void migrate(Context context) throws Exception { // 在 Flyway 提供的数据库连接上执行当前版本的数据迁移，保持迁移中的关联关系。
    BackfillTeachingNotices.migrate(context.getConnection());
  }
}
