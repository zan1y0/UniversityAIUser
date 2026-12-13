/**
 * 文件说明：每日学习统计任务的配置装配，提供按配置时区运行的可注入时钟。
 */
package com.kaoyan.ai.infrastructure.task;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 每日学习统计任务配置。
 *
 * <p>把时区从配置解析成 {@link Clock}，业务代码只依赖 {@code Clock}，
 * 测试可以替换成固定时钟验证跨日边界，不需要修改系统时间。</p>
 */
@Configuration
public class LearningStatisticsConfiguration {

  /**
   * 任务专用时钟：固定使用配置时区，避免依赖服务器默认时区。
   *
   * @param properties 每日学习统计配置
   * @return 指定时区的系统时钟
   */
  @Bean
  public Clock learningStatisticsClock(LearningStatisticsProperties properties) { // 任务专用时钟：固定使用配置时区，避免依赖服务器默认时区。
    ZoneId zone = ZoneId.of(properties.getZone());
    return Clock.system(zone);
  }
}
