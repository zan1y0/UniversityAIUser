/**
 * 文件说明：每日学习统计任务的 Quartz 装配，注册 JobDetail 与按配置 Cron、时区触发的 CronTrigger。
 */
package com.kaoyan.ai.config;

import com.kaoyan.ai.task.analytics.DailyLearningStatisticsQuartzJob;
import java.time.ZoneId;
import java.util.TimeZone;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.TriggerBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 每日学习统计的 Quartz 调度配置。
 *
 * <p>Cron 和时区仍来自 {@code app.task.learning-statistics.*}：Cron 写错或时区非法时
 * 在启动阶段直接抛出异常（快速失败），不会等到触发时才发现；触发时间显式使用配置时区，
 * 不依赖 JVM 默认时区。</p>
 *
 * <p>Misfire 策略为 DO_NOTHING：停机期间错过的触发不自动补跑，避免重启瞬间重复扫库；
 * 需要补跑历史日期时调用 {@link com.kaoyan.ai.task.analytics.DailyLearningStatisticsTask#runForDate}，
 * 业务表 {@code scheduled_task_runs} 保证同一天不会被重复统计。</p>
 *
 * <p>开关关闭（{@code app.task.learning-statistics.enabled=false}）时不注册 JobDetail 和 Trigger，
 * Quartz 调度器不会触发任何统计任务。</p>
 */
@Configuration
@ConditionalOnProperty(
    name = "app.task.learning-statistics.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class LearningStatisticsQuartzConfiguration {

  /** 任务分组名，与项目内其他 Quartz 任务区分。 */
  public static final String JOB_GROUP = "learning-statistics";

  /** JobDetail 名称。 */
  public static final String JOB_NAME = "dailyLearningStatisticsJob";

  /** CronTrigger 名称。 */
  public static final String TRIGGER_NAME = "dailyLearningStatisticsTrigger";

  /**
   * 注册每日学习统计 JobDetail。
   *
   * @return 可被 CronTrigger 引用的任务描述
   */
  @Bean
  public JobDetail dailyLearningStatisticsJobDetail() { // 创建每日学习统计的 JobDetail。
    return JobBuilder.newJob(DailyLearningStatisticsQuartzJob.class)
        .withIdentity(JOB_NAME, JOB_GROUP)
        .withDescription("每日学习统计：按配置 Cron 统计前一天的学习数据")
        .storeDurably()
        .requestRecovery(true)
        .build();
  }

  /**
   * 注册每日学习统计 CronTrigger。
   *
   * <p>Cron 与统计服务共用 {@code app.task.learning-statistics.cron/zone} 配置，
   * 触发时刻与统计日界处于同一时区。</p>
   *
   * @param jobDetail 每日学习统计 JobDetail
   * @param properties 每日学习统计配置
   * @return 按配置 Cron 触发的 CronTrigger
   */
  @Bean
  public CronTrigger dailyLearningStatisticsTrigger(
      JobDetail dailyLearningStatisticsJobDetail, LearningStatisticsProperties properties) { // 创建按配置 Cron 和时区触发的 CronTrigger。
    TimeZone zone = TimeZone.getTimeZone(ZoneId.of(properties.getZone()));
    return TriggerBuilder.newTrigger()
        .forJob(dailyLearningStatisticsJobDetail)
        .withIdentity(TRIGGER_NAME, JOB_GROUP)
        .withDescription("每日学习统计 Cron 触发器")
        .withSchedule(
            CronScheduleBuilder.cronSchedule(properties.getCron())
                .inTimeZone(zone)
                .withMisfireHandlingInstructionDoNothing())
        .build();
  }
}