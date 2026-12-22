/**
 * 文件说明：定时任务线程池配置，隔离 Kafka 补发、后台任务轮询、日志清理等周期任务。
 */
package com.kaoyan.ai.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 为 Spring 定时任务提供独立线程池，避免单个外部依赖超时拖住全部后台任务。
 */
@Configuration
public class SchedulingConfiguration implements SchedulingConfigurer {

  private final int poolSize;

  public SchedulingConfiguration(@Value("${app.scheduling.pool-size:8}") int poolSize) {
    this.poolSize = Math.max(2, poolSize);
  }

  /**
   * 默认 Spring 调度器只有一个线程，任何一个 @Scheduled 方法阻塞都会导致其他任务停摆。
   *
   * @return 供 @Scheduled 任务共用的线程池调度器
   */
  @Bean
  public ThreadPoolTaskScheduler taskScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(poolSize);
    scheduler.setThreadNamePrefix("kaoyan-scheduler-");
    scheduler.setWaitForTasksToCompleteOnShutdown(true);
    scheduler.setAwaitTerminationSeconds(5);
    scheduler.initialize();
    return scheduler;
  }

  @Override
  public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
    taskRegistrar.setTaskScheduler(taskScheduler());
  }
}