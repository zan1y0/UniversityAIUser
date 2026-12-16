/**
 * 文件说明：每日学习统计实体，对应用户每天一条的学习时长与答题统计结果。
 */
package com.kaoyan.ai.model.analytics.data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 每日学习统计结果。
 *
 * <p>由每日定时任务按「用户 + 统计日期」幂等写入，唯一约束为
 * {@code (user_id, statistics_date)}。{@code accuracyRate} 为百分比（0-100），
 * 没有已判分答题时为 {@code null}，避免用 0 冒充“正确率 0%”。</p>
 *
 * @param userId 用户 ID
 * @param statisticsDate 统计日期（自然日，按任务配置时区计算）
 * @param studyMinutes 学习时长（分钟，保留 4 位小数）
 * @param answeredCount 当日答题数（每次提交算一次，含未判分）
 * @param correctCount 当日判为正确的答题数
 * @param wrongCount 当日判为错误的答题数
 * @param undeterminedCount 当日已提交但尚未判分的答题数
 * @param accuracyRate 正确率百分比（正确 / 已判分 × 100，保留 2 位小数；分母为 0 时为 null）
 * @param createdAt 记录创建时间
 * @param updatedAt 记录最后更新时间
 */
public record DailyLearningStatistics(
    String userId,
    LocalDate statisticsDate,
    BigDecimal studyMinutes,
    int answeredCount,
    int correctCount,
    int wrongCount,
    int undeterminedCount,
    BigDecimal accuracyRate,
    LocalDateTime createdAt,
    LocalDateTime updatedAt) {}
