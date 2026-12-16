/**
 * 文件说明：每日学习统计的 Quartz Job，由 CronTrigger 触发并把执行委托给业务任务入口。
 */
package com.kaoyan.ai.task.analytics;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * 每日学习统计 Quartz Job。
 *
 * <p>只负责把 Quartz 的调度触发转交给 {@link DailyLearningStatisticsTask#runDaily()}；
 * 统计口径、幂等抢占和异常日志都在业务侧，Job 本身不做业务判断。</p>
 *
 * <p>并发控制：{@link DisallowConcurrentExecution} 阻止同一个 JobDetail 并发执行；
 * 多实例部署时跨实例的重复触发仍由业务表 {@code scheduled_task_runs} 主键抢占兜底。</p>
 */
@DisallowConcurrentExecution
public class DailyLearningStatisticsQuartzJob extends QuartzJobBean {

  private final DailyLearningStatisticsTask task;

  /**
   * 创建 Quartz Job。
   *
   * @param task 每日学习统计任务入口
   */
  public DailyLearningStatisticsQuartzJob(DailyLearningStatisticsTask task) { // 初始化DailyLearningStatisticsQuartzJob，保存依赖或初始数据。
    this.task = task;
  }

  /**
   * Quartz 触发时执行每日学习统计。
   *
   * <p>异常已在 {@link DailyLearningStatisticsTask#runDaily()} 内部捕获并记录，
   * 不会抛回 Quartz，避免影响其他 Trigger 的调度。</p>
   *
   * @param context Quartz 执行上下文
   */
  @Override
  protected void executeInternal(JobExecutionContext context) { // 由 Quartz 线程调用，委托业务任务执行每日统计。
    task.runDaily();
  }
}