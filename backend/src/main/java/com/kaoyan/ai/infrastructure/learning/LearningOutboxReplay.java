/**
 * 文件说明：停机超过消息保留期时按需重放永久保存的作答事实，保持原 attemptId 和发生时间。
 */
package com.kaoyan.ai.infrastructure.learning;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.practice.PracticeService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 停机超过消息保留期时按需重放永久保存的作答事实，保持原 attemptId 和发生时间。 */
@Component
@ConditionalOnProperty(name = "app.learning.replay", havingValue = "true")
public class LearningOutboxReplay implements ApplicationRunner {
  private final JdbcTemplate jdbc;
  private final RecordRepository db;
  private final PracticeService practice;
  public LearningOutboxReplay(JdbcTemplate jdbc, RecordRepository db, PracticeService practice) { // 初始化LearningOutboxReplay，保存依赖或初始数据。
    this.jdbc = jdbc; this.db = db; this.practice = practice;
  }
  @Override
  @Transactional
  public void run(ApplicationArguments args) { // 按启动参数重放学习事件发件箱数据。
    for (ObjectNode row : db.scan("attempts", "user", "attempt")) {
      practice.replayStoredAnswer(row.path("user").asText(), (ObjectNode) row.path("attempt"));
    }
    jdbc.update("UPDATE learning_outbox SET status = 'PENDING', next_attempt_at = CURRENT_TIMESTAMP "
        + "WHERE event_type = 'answer_submit'");
  }
}
