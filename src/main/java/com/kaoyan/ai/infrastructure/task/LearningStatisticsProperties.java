/**
 * 文件说明：绑定 app.task.learning-statistics 配置，集中保存每日学习统计任务的开关、Cron、时区和批处理参数。
 */
package com.kaoyan.ai.infrastructure.task;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 每日学习统计任务配置（前缀 {@code app.task.learning-statistics}）。
 *
 * <p>默认每天凌晨 2:00（Asia/Shanghai）统计前一天。所有参数都允许通过环境变量覆盖，
 * 便于测试手动触发和调整批次大小。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.task.learning-statistics")
public class LearningStatisticsProperties {

  /**
   * 任务总开关；false 时不会创建定时任务 Bean，手动触发入口也不可用。
   */
  private boolean enabled = true;

  /**
   * 6 段 Spring Cron 表达式，默认每天 02:00:00。
   */
  private String cron = "0 0 2 * * ?";

  /**
   * 统计日界与 Cron 使用的时区，默认 Asia/Shanghai，不依赖服务器默认时区。
   */
  private String zone = "Asia/Shanghai";

  /**
   * 候选用户 keyset 分页每批条数。
   */
  private int batchSize = 200;

  /**
   * 单用户写入失败后的额外重试次数（0 表示不重试）。
   */
  private int retryAttempts = 2;

  /**
   * 单用户重试的基础退避毫秒数，第 n 次重试等待 n 倍。
   */
  private long retryBackoffMillis = 200L;

  /**
   * RUNNING 记录超过该分钟数仍未收尾时视为僵死，允许新执行接管；0 表示立即接管。
   */
  private long staleRunMinutes = 60L;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public String getCron() {
    return cron;
  }

  public void setCron(String cron) {
    this.cron = cron;
  }

  public String getZone() {
    return zone;
  }

  public void setZone(String zone) {
    this.zone = zone;
  }

  public int getBatchSize() {
    return batchSize;
  }

  public void setBatchSize(int batchSize) {
    this.batchSize = batchSize;
  }

  public int getRetryAttempts() {
    return retryAttempts;
  }

  public void setRetryAttempts(int retryAttempts) {
    this.retryAttempts = retryAttempts;
  }

  public long getRetryBackoffMillis() {
    return retryBackoffMillis;
  }

  public void setRetryBackoffMillis(long retryBackoffMillis) {
    this.retryBackoffMillis = retryBackoffMillis;
  }

  public long getStaleRunMinutes() {
    return staleRunMinutes;
  }

  public void setStaleRunMinutes(long staleRunMinutes) {
    this.staleRunMinutes = staleRunMinutes;
  }
}
