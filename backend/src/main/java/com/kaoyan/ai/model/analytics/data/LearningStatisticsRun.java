/**
 * 文件说明：每日学习统计任务的执行结果，供定时任务日志、手动触发接口和测试复用。
 */
package com.kaoyan.ai.model.analytics.data;

import java.time.LocalDate;

/**
 * 一次每日学习统计执行的结果摘要。
 *
 * @param statisticsDate 统计日期
 * @param status SUCCESS / FAILED / SKIPPED
 * @param executed 是否真正执行（false 表示已有成功记录或另一执行者持有锁）
 * @param processedUsers 处理用户数
 * @param succeededUsers 成功用户数
 * @param failedUsers 失败用户数
 * @param durationMillis 执行耗时（毫秒）
 * @param message 跳过或失败原因摘要，成功时为 null
 */
public record LearningStatisticsRun(
    LocalDate statisticsDate,
    String status,
    boolean executed,
    int processedUsers,
    int succeededUsers,
    int failedUsers,
    long durationMillis,
    String message) {}
