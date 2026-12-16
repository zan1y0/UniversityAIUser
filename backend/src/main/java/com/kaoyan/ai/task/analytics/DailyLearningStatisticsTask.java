/**
 * 文件说明：每日学习统计定时任务入口，负责按配置 Cron 触发、记录起止日志并委托业务服务执行统计。
 */
package com.kaoyan.ai.task.analytics;

import com.kaoyan.ai.model.analytics.data.LearningStatisticsRun;
import com.kaoyan.ai.service.analytics.LearningStatisticsService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 每日学习统计定时任务。
 *
 * <p>默认每天凌晨 2:00 统计前一天；Cron 和时区都来自配置，不硬编码在业务逻辑中。
 * 只负责触发和日志，SQL 与聚合逻辑在 {@link LearningStatisticsService}。</p>
 *
 * <p>多实例说明：不依赖本机内存锁，执行权由数据库 {@code scheduled_task_runs}
 * 的 {@code (task_name, run_date)} 主键抢占；同一时刻只有一个实例能跑同一天，
 * 其他实例会记录 SKIPPED 后正常返回。</p>
 */
@Component
@ConditionalOnProperty(
    name = "app.task.learning-statistics.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class DailyLearningStatisticsTask {

  private static final Logger log = LoggerFactory.getLogger(DailyLearningStatisticsTask.class);

  private final LearningStatisticsService service;
  private final Clock clock;

  /**
   * 创建定时任务入口。
   *
   * @param service 每日学习统计业务服务
   * @param clock 任务专用时钟
   */
  public DailyLearningStatisticsTask(LearningStatisticsService service, Clock clock) { // 初始化DailyLearningStatisticsTask，保存依赖或初始数据。
    this.service = service;
    this.clock = clock;
  }

  /**
   * 每天按配置的 Cron 统计前一天。
   *
   * <p>任务异常只记录日志并交给下一次重跑，不向调度线程继续抛出，避免影响调度器；
   * 失败状态已由服务写入 {@code scheduled_task_runs}。</p>
   */
  @Scheduled(
      cron = "${app.task.learning-statistics.cron:0 0 2 * * ?}",
      zone = "${app.task.learning-statistics.zone:Asia/Shanghai}")
  public void runDaily() { // 每天按配置的 Cron 统计前一天。
    LocalDate date = service.previousDay();
    log.info(
        "每日学习统计任务开始：触发时间={}，时区={}，统计日期={}",
        ZonedDateTime.now(clock),
        clock.getZone(),
        date);
    try {
      LearningStatisticsRun run = service.run(date);
      log.info(
          "每日学习统计任务结束：统计日期={}，状态={}，是否执行={}，总处理用户数={}，成功用户数={}，失败用户数={}，总耗时={}ms",
          date,
          run.status(),
          run.executed(),
          run.processedUsers(),
          run.succeededUsers(),
          run.failedUsers(),
          run.durationMillis());
    } catch (RuntimeException error) {
      log.error(
          "每日学习统计任务失败：统计日期={}，原因={}；修复后可手动触发同一日期重跑",
          date,
          error.getMessage(),
          error);
    }
  }

  /**
   * 手动触发指定日期统计，供测试、运维补跑或接口调用。
   *
   * <p>与定时触发共用同一套幂等和抢占逻辑，重复调用不会产生重复数据。</p>
   *
   * @param date 统计日期
   * @return 本次执行结果
   */
  public LearningStatisticsRun runForDate(LocalDate date) { // 手动触发指定日期统计，供测试、运维补跑或接口调用。
    return service.run(date);
  }
}
