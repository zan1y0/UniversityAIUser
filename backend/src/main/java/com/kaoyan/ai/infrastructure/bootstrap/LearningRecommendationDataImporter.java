/**
 * 文件说明：本地开发演示题组导入器。仅在 app.seed-learning-recommendation=true 时执行，
 * 脚本可重复运行；不修改真实题库，只补足演示所需的基础/中等/困难题。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "app.seed-learning-recommendation", havingValue = "true")
public class LearningRecommendationDataImporter implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(LearningRecommendationDataImporter.class);

  private final JdbcTemplate jdbc;
  private final String location;

  public LearningRecommendationDataImporter(
      JdbcTemplate jdbc,
      @Value("${app.seed-learning-recommendation-script:db/demo/learning-recommendation-demo.sql}")
          String location) { // 初始化LearningRecommendationDataImporter，保存依赖或初始数据。
    this.jdbc = jdbc;
    this.location = location;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) { // 读取配置的 SQL 资源并导入学习推荐演示数据。
    try {
      String sql =
          new String(
              new ClassPathResource(location).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      StringBuilder cleaned = new StringBuilder();
      for (String line : sql.split("\\R")) {
        if (line.strip().startsWith("--")) continue;
        cleaned.append(line).append('\n');
      }
      List<String> statements = new ArrayList<>();
      for (String statement : cleaned.toString().split(";"))
        if (!statement.isBlank()) statements.add(statement);
      for (String statement : statements) jdbc.execute(statement);
      Integer count =
          jdbc.queryForObject(
              "select count(*) from questions where id like '90000000-0000-4000-8000-00000000000%'",
              Integer.class);
      log.info("学习推荐演示题组就绪：{} 道", count);
    } catch (Exception e) {
      log.warn("学习推荐演示题组导入失败（不影响启动）：{}", e.getMessage());
    }
  }
}
