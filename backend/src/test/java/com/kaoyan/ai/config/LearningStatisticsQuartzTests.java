/**
 * 文件说明：每日学习统计 Quartz 调度测试，验证 CronTrigger 的表达式、时区、misfire 策略和任务类注册正确。
 */
package com.kaoyan.ai.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.kaoyan.ai.task.analytics.DailyLearningStatisticsQuartzJob;
import com.kaoyan.ai.task.analytics.DailyLearningStatisticsTask;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 每日学习统计 Quartz 调度测试。
 *
 * <p>验证：JobDetail 与 CronTrigger 已注册到 Quartz 调度器；Cron 与时区取自
 * {@code app.task.learning-statistics.*}；misfire 策略为不补跑；按上海时区
 * 下一次触发时刻为凌晨 2 点；Job 禁止并发执行；旧入口不再保留 {@code @Scheduled}。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:learning-statistics-quartz;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.seed-local=false"
    })
class LearningStatisticsQuartzTests {

  @Autowired private Scheduler scheduler;
  @Autowired private LearningStatisticsProperties properties;

  @Test
  void registersCronTriggerFromConfigurationWithDisallowConcurrentExecution() throws Exception { // 验证 Quartz 按配置注册任务与触发器。
    JobKey jobKey =
        JobKey.jobKey(
            LearningStatisticsQuartzConfiguration.JOB_NAME, LearningStatisticsQuartzConfiguration.JOB_GROUP);
    JobDetail job = scheduler.getJobDetail(jobKey);
    assertNotNull(job, "JobDetail 必须已注册到 Quartz 调度器");
    assertEquals(DailyLearningStatisticsQuartzJob.class, job.getJobClass());
    assertNotNull(
        DailyLearningStatisticsQuartzJob.class.getAnnotation(DisallowConcurrentExecution.class),
        "Job 必须标记 @DisallowConcurrentExecution 防止并发执行");

    TriggerKey triggerKey =
        TriggerKey.triggerKey(
            LearningStatisticsQuartzConfiguration.TRIGGER_NAME, LearningStatisticsQuartzConfiguration.JOB_GROUP);
    CronTrigger trigger = (CronTrigger) scheduler.getTrigger(triggerKey);
    assertNotNull(trigger, "CronTrigger 必须已注册到 Quartz 调度器");
    assertEquals(properties.getCron(), trigger.getCronExpression());
    assertEquals(properties.getZone(), trigger.getTimeZone().getID());
    assertEquals(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING, trigger.getMisfireInstruction());
  }

  @Test
  void nextFireTimeIsTwoAmInConfiguredZone() throws Exception { // 验证下一次触发时刻按配置时区的凌晨 2 点计算。
    CronTrigger trigger =
        (CronTrigger)
            scheduler.getTrigger(
                TriggerKey.triggerKey(
                    LearningStatisticsQuartzConfiguration.TRIGGER_NAME,
                    LearningStatisticsQuartzConfiguration.JOB_GROUP));
    assertNotNull(trigger);

    // 选未来时间点，避免 Quartz 把早于 Trigger 启动时间的查询基准纠正为启动时刻。
    // 2027-07-01 00:30（Asia/Shanghai），下一次触发应为 2027-07-01 02:00（Asia/Shanghai）。
    Date next = trigger.getFireTimeAfter(Date.from(Instant.parse("2027-06-30T16:30:00Z")));
    assertNotNull(next);
    assertEquals(Instant.parse("2027-06-30T18:00:00Z"), next.toInstant());
  }

  @Test
  void legacyTaskNoLongerScheduledBySpring() { // 验证旧任务入口已去掉 @Scheduled，避免与 Quartz 双重触发。
    for (Method method : DailyLearningStatisticsTask.class.getDeclaredMethods()) {
      assertNull(method.getAnnotation(Scheduled.class), method.getName() + " 不应再有 @Scheduled");
    }
  }
}