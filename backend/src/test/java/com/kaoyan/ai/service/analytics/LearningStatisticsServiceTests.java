/**
 * 文件说明：每日学习统计集成测试，用内存 H2 验证真实 SQL、幂等写入、失败重跑、跨日边界和数据库抢占。
 */
package com.kaoyan.ai.service.analytics;

import com.kaoyan.ai.model.analytics.data.LearningStatisticsRun;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.config.LearningStatisticsProperties;
import com.kaoyan.ai.model.analytics.data.DailyLearningStatistics;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.mapper.analytics.LearningStatisticsMapper;
import com.kaoyan.ai.mapper.auth.UserAccountMapper;
import com.kaoyan.ai.task.analytics.DailyLearningStatisticsTask;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 每日学习统计集成测试。
 *
 * <p>每个测试方法在独立事务中执行并回滚，避免不同用例的日期数据互相影响。
 * 覆盖：真实记录聚合、连续执行幂等、正确率精度与除零、无记录用户、无效数据失败后重跑、
 * 跨午夜归日、RUNNING 抢占与僵死接管。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:learning-statistics;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.seed-local=false",
      "app.task.learning-statistics.retry-attempts=0",
      "app.task.learning-statistics.batch-size=2",
      "app.task.learning-statistics.stale-run-minutes=60"
    })
@Transactional
class LearningStatisticsServiceTests {

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private static final LocalDate TODAY = LocalDate.now(ZONE);

  @Autowired private LearningStatisticsService service;
  @Autowired private LearningStatisticsMapper mapper;
  @Autowired private UserAccountMapper users;
  @Autowired private DailyLearningStatisticsTask task;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private LearningStatisticsProperties properties;
  @Autowired private Clock clock;

  @Test
  void bindsCronAndZoneFromConfiguration() { // 验证统计调度表达式和时区正确绑定。
    assertEquals("0 0 2 * * ?", properties.getCron());
    assertEquals("Asia/Shanghai", properties.getZone());
    assertEquals(ZoneId.of("Asia/Shanghai"), clock.getZone());
    assertEquals(60L, properties.getStaleRunMinutes());
  }

  @Test
  void aggregatesRealRecordsForPreviousDayAndIsIdempotent() { // 验证前一日真实学习记录聚合及重复执行的幂等性。
    LocalDate date = TODAY.minusDays(1);
    String user = newUser();

    insertAttempt(user, "a1", at(date, 10, 0), true);
    insertAttempt(user, "a2", at(date, 11, 0), false);
    insertAttempt(user, "a3", at(date, 12, 0), null);
    insertAttempt(user, "a4", date.atTime(23, 59, 30).atZone(ZONE).toInstant(), true);
    // 次日 00:00:30 的答题不能算进前一天。
    insertAttempt(user, "a5", date.plusDays(1).atTime(0, 0, 30).atZone(ZONE).toInstant(), true);

    insertStudyEvent(
        user, "e1", at(date, 9, 0), at(date, 9, 30));
    insertStudyEvent(
        user, "e2", at(date, 9, 20), at(date, 9, 40));
    insertStudyEvent(
        user, "e3", date.atTime(23, 50).atZone(ZONE).toInstant(),
        date.plusDays(1).atTime(0, 10).atZone(ZONE).toInstant());
    // 前一天 23:50 跨到统计日 00:10，只能计入统计日的 10 分钟。
    insertStudyEvent(
        user, "e4", date.minusDays(1).atTime(23, 50).atZone(ZONE).toInstant(),
        date.atTime(0, 10).atZone(ZONE).toInstant());

    LearningStatisticsRun first = task.runForDate(date);
    assertEquals("SUCCESS", first.status());
    assertTrue(first.executed());
    assertEquals(1, first.processedUsers());
    assertEquals(1, first.succeededUsers());
    assertEquals(0, first.failedUsers());

    DailyLearningStatistics row = mapper.findByUserAndDate(user, date);
    assertNotNull(row);
    assertDecimal("60.0000", row.studyMinutes());
    assertEquals(4, row.answeredCount());
    assertEquals(2, row.correctCount());
    assertEquals(1, row.wrongCount());
    assertEquals(1, row.undeterminedCount());
    assertDecimal("66.67", row.accuracyRate());

    LearningStatisticsRun second = task.runForDate(date);
    assertFalse(second.executed());
    assertEquals("SKIPPED", second.status());
    assertEquals(
        1,
        countRows(
            "SELECT COUNT(*) FROM daily_learning_statistics WHERE user_id=? AND statistics_date=?",
            user,
            Date.valueOf(date)));
    assertEquals("SUCCESS", mapper.findRunStatus(LearningStatisticsService.TASK_NAME, date));

    DailyLearningStatistics afterSecondRun = mapper.findByUserAndDate(user, date);
    assertDecimal("60.0000", afterSecondRun.studyMinutes());
    assertEquals(4, afterSecondRun.answeredCount());
  }

  @Test
  void handlesZeroAnswerUserAndKeepsAccuracyPrecision() { // 验证零作答用户统计和正确率精度。
    LocalDate date = TODAY.minusDays(2);
    String studyOnly = newUser();
    insertStudyEvent(studyOnly, "s1", at(date, 10, 0), at(date, 10, 30));
    String inactive = newUser();

    String graded = newUser();
    insertAttempt(graded, "g1", at(date, 13, 0), true);
    insertAttempt(graded, "g2", at(date, 14, 0), false);
    insertAttempt(graded, "g3", at(date, 15, 0), false);

    LearningStatisticsRun run = task.runForDate(date);
    assertEquals("SUCCESS", run.status());
    assertEquals(2, run.processedUsers());
    assertEquals(2, run.succeededUsers());

    DailyLearningStatistics noAnswer = mapper.findByUserAndDate(studyOnly, date);
    assertNotNull(noAnswer);
    assertDecimal("30.0000", noAnswer.studyMinutes());
    assertEquals(0, noAnswer.answeredCount());
    assertEquals(0, noAnswer.correctCount());
    assertEquals(0, noAnswer.wrongCount());
    assertEquals(0, noAnswer.undeterminedCount());
    assertNull(noAnswer.accuracyRate(), "没有已判分答题时正确率必须为 null，不能出现除零");

    assertNull(mapper.findByUserAndDate(inactive, date), "没有学习行为的用户不应生成统计行");

    DailyLearningStatistics gradedRow = mapper.findByUserAndDate(graded, date);
    assertNotNull(gradedRow);
    assertEquals(3, gradedRow.answeredCount());
    assertEquals(1, gradedRow.correctCount());
    assertEquals(2, gradedRow.wrongCount());
    assertDecimal("33.33", gradedRow.accuracyRate());
  }

  @Test
  void marksFailedRunWhenOneUserDataIsInvalidAndAllowsRerun() { // 验证无效用户数据使统计标记失败且允许重跑。
    LocalDate date = TODAY.minusDays(3);
    String good = newUser();
    insertAttempt(good, "ok", at(date, 10, 0), true);

    String bad = newUser();
    Instant created = at(date, 11, 0);
    jdbc.update(
        "INSERT INTO attempts(id,owner_id,version,payload,created_at,updated_at) VALUES(?,?,?,?,?,?)",
        "bad-" + bad,
        bad,
        1,
        "{not-json",
        Timestamp.from(created),
        Timestamp.from(created));

    LearningStatisticsRun failed = task.runForDate(date);
    assertEquals("FAILED", failed.status());
    assertTrue(failed.executed());
    assertEquals(2, failed.processedUsers());
    assertEquals(1, failed.succeededUsers());
    assertEquals(1, failed.failedUsers());
    assertNotNull(mapper.findByUserAndDate(good, date));
    assertNull(mapper.findByUserAndDate(bad, date), "失败用户不能留下部分统计结果");
    assertEquals("FAILED", mapper.findRunStatus(LearningStatisticsService.TASK_NAME, date));

    // 修复脏数据后按同一天重跑：FAILED 记录允许被接管。
    jdbc.update("DELETE FROM attempts WHERE owner_id=?", bad);
    LearningStatisticsRun retried = task.runForDate(date);
    assertEquals("SUCCESS", retried.status());
    assertTrue(retried.executed());
    assertEquals(1, retried.processedUsers());
    assertEquals(1, retried.succeededUsers());
    assertEquals(0, retried.failedUsers());
    assertEquals("SUCCESS", mapper.findRunStatus(LearningStatisticsService.TASK_NAME, date));
    assertEquals(
        1,
        countRows(
            "SELECT COUNT(*) FROM daily_learning_statistics WHERE user_id=? AND statistics_date=?",
            good,
            Date.valueOf(date)));
  }

  @Test
  void skipsFreshRunningRunAndTakesOverStaleRunningRun() { // 验证跳过仍在运行的任务并接管过期任务。
    LocalDate date = TODAY.minusDays(4);
    mapper.insertRun(LearningStatisticsService.TASK_NAME, date, "other-instance-token");

    LearningStatisticsRun skipped = task.runForDate(date);
    assertFalse(skipped.executed());
    assertEquals("SKIPPED", skipped.status());

    Timestamp stale = Timestamp.from(Instant.now().minus(Duration.ofHours(2)));
    jdbc.update(
        "UPDATE scheduled_task_runs SET started_at=? WHERE task_name=? AND run_date=?",
        stale,
        LearningStatisticsService.TASK_NAME,
        Date.valueOf(date));

    LearningStatisticsRun takenOver = task.runForDate(date);
    assertTrue(takenOver.executed());
    assertEquals("SUCCESS", takenOver.status());
    assertEquals("SUCCESS", mapper.findRunStatus(LearningStatisticsService.TASK_NAME, date));
  }

  private String newUser() { // 创建学习统计使用的测试用户。
    String id = UUID.randomUUID().toString();
    users.insert(new UserAccount(id, "stats_" + id.substring(0, 8), "统计测试用户", "{noop}"));
    return id;
  }

  private void insertAttempt(String userId, String suffix, Instant createdAt, Boolean correct) { // 插入指定时间的测试作答记录。
    ObjectNode payload =
        Jsons.obj(
            "id",
            "attempt-" + suffix,
            "createdAt",
            createdAt.toString(),
            "submittedAt",
            createdAt.toString());
    if (correct != null) {
      payload.put("correct", correct);
    }
    jdbc.update(
        "INSERT INTO attempts(id,owner_id,version,payload,created_at,updated_at) VALUES(?,?,?,?,?,?)",
        "attempt-" + suffix,
        userId,
        1,
        payload.toString(),
        Timestamp.from(createdAt),
        Timestamp.from(createdAt));
  }

  private void insertStudyEvent(String userId, String suffix, Instant start, Instant end) { // 插入指定时间的测试学习行为事件。
    ObjectNode event =
        Jsons.obj(
            "eventId",
            "event-" + suffix,
            "type",
            "practice",
            "startAt",
            start.toString(),
            "endAt",
            end.toString());
    ObjectNode payload =
        Jsons.obj(
            "id",
            "event-" + suffix,
            "event",
            event,
            "effectiveMinutes",
            Duration.between(start, end).toMillis() / 60000.0);
    Timestamp createdAt = Timestamp.from(end);
    jdbc.update(
        "INSERT INTO study_events(id,owner_id,version,payload,created_at,updated_at) VALUES(?,?,?,?,?,?)",
        "event-" + suffix,
        userId,
        1,
        payload.toString(),
        createdAt,
        createdAt);
  }

  private static Instant at(LocalDate date, int hour, int minute) { // 将测试日期和时间转换为时间点。
    return date.atTime(hour, minute).atZone(ZONE).toInstant();
  }

  private int countRows(String sql, Object... args) { // 查询测试表中的记录数量。
    Integer count = jdbc.queryForObject(sql, Integer.class, args);
    return count == null ? 0 : count;
  }

  private static void assertDecimal(String expected, BigDecimal actual) { // 校验统计小数值与预期一致。
    assertNotNull(actual, "统计值不能为空");
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "期望 " + expected + "，实际 " + actual);
  }
}
