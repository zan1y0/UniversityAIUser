/**
 * 文件说明：每日学习统计持久化接口，提供候选用户分页、按日期读取原始记录、
 * 统计结果幂等写入以及定时任务执行状态抢占/收尾能力。
 */
package com.kaoyan.ai.mapper.analytics;

import com.kaoyan.ai.mapper.record.AggregateMapper;

import com.kaoyan.ai.model.analytics.data.DailyLearningStatistics;
import com.kaoyan.ai.model.record.dto.projection.OwnerPayload;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 {@code resources/mapper/analytics/LearningStatisticsMapper.xml}。
 *
 * <p>这里刻意不复用通用 {@code AggregateMapper}：每日统计需要按
 * {@code created_at} 范围过滤、按 owner 做 keyset 分页，而通用仓储只支持
 * 按 owner 全量读取。所有参数都使用 {@code #{}} 绑定，表名不拼接到 SQL 中。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface LearningStatisticsMapper {

  /**
   * 分页查询指定日期前后（放宽一天）有答题或学习记录的用户，按 owner_id 升序返回。
   *
   * @param from 数据库 created_at 下界（含）
   * @param to 数据库 created_at 上界（不含）
   * @param after 上一批最后一个 owner_id；首批传空字符串
   * @param limit 本批最大条数
   * @return 去重后的用户 ID 列表，无匹配时为空列表
   */
  List<String> findCandidateUserIds(
      @Param("from") Timestamp from,
      @Param("to") Timestamp to,
      @Param("after") String after,
      @Param("limit") int limit); // 分页查询指定日期前后（放宽一天）有答题或学习记录的用户，按 owner_id 升序返回。

  /**
   * 批量查询一批用户一段时间内答题记录的原始 JSON，避免逐用户查询造成 N+1。
   *
   * @param owners 用户 ID 列表，调用方保证非空
   * @param from 数据库 created_at 下界（含）
   * @param to 数据库 created_at 上界（不含）
   * @return 原始记录投影，按 owner_id、created_at、id 升序；无记录时为空列表
   */
  List<OwnerPayload> findAttemptPayloads(
      @Param("owners") List<String> owners,
      @Param("from") Timestamp from,
      @Param("to") Timestamp to); // 批量查询一批用户一段时间内答题记录的原始 JSON，避免逐用户查询造成 N+1。

  /**
   * 批量查询一批用户一段时间内学习事件记录的原始 JSON。
   *
   * @param owners 用户 ID 列表，调用方保证非空
   * @param from 数据库 created_at 下界（含）
   * @param to 数据库 created_at 上界（不含）
   * @return 原始记录投影，按 owner_id、created_at、id 升序；无记录时为空列表
   */
  List<OwnerPayload> findStudyEventPayloads(
      @Param("owners") List<String> owners,
      @Param("from") Timestamp from,
      @Param("to") Timestamp to); // 批量查询一批用户一段时间内学习事件记录的原始 JSON。

  /**
   * 尝试创建一条 RUNNING 的执行记录；主键冲突说明该日期已被其他执行者占用。
   *
   * @param taskName 任务名
   * @param runDate 统计日期
   * @param runToken 本次执行的唯一令牌
   * @return 1 表示抢占成功
   */
  int insertRun(
      @Param("taskName") String taskName,
      @Param("runDate") LocalDate runDate,
      @Param("runToken") String runToken); // 尝试创建一条 RUNNING 的执行记录。

  /**
   * 重试执行时接管失败记录，或接管超过阈值仍为 RUNNING 的僵死记录。
   *
   * @param taskName 任务名
   * @param runDate 统计日期
   * @param runToken 本次执行的唯一令牌
   * @param staleBefore 早于该时间仍处于 RUNNING 的记录视为僵死
   * @return 1 表示接管成功
   */
  int reclaimStaleRun(
      @Param("taskName") String taskName,
      @Param("runDate") LocalDate runDate,
      @Param("runToken") String runToken,
      @Param("staleBefore") Timestamp staleBefore); // 重试执行时接管失败记录，或接管超过阈值仍为 RUNNING 的僵死记录。

  /**
   * 写入执行结果；只有令牌匹配时才允许更新，防止过期执行覆盖新执行的状态。
   *
   * @param taskName 任务名
   * @param runDate 统计日期
   * @param runToken 本次执行的唯一令牌
   * @param status 最终状态（SUCCESS / FAILED）
   * @param processed 处理用户数
   * @param succeeded 成功用户数
   * @param failed 失败用户数
   * @param failureReason 失败原因摘要，成功时为 null
   * @return 实际更新行数，0 表示令牌已过期
   */
  int finishRun(
      @Param("taskName") String taskName,
      @Param("runDate") LocalDate runDate,
      @Param("runToken") String runToken,
      @Param("status") String status,
      @Param("processed") int processed,
      @Param("succeeded") int succeeded,
      @Param("failed") int failed,
      @Param("failureReason") String failureReason); // 写入执行结果。

  /**
   * 查询指定日期的执行状态。
   *
   * @param taskName 任务名
   * @param runDate 统计日期
   * @return RUNNING / SUCCESS / FAILED；无记录时为 null
   */
  String findRunStatus(@Param("taskName") String taskName, @Param("runDate") LocalDate runDate); // 查询指定日期的执行状态。

  /**
   * 查询某用户某天的统计结果。
   *
   * @param userId 用户 ID
   * @param statisticsDate 统计日期
   * @return 统计结果；不存在时为 null
   */
  DailyLearningStatistics findByUserAndDate(
      @Param("userId") String userId, @Param("statisticsDate") LocalDate statisticsDate); // 查询某用户某天的统计结果。

  /**
   * 按 (user_id, statistics_date) 幂等写入统计结果：存在则覆盖指标，不累加。
   *
   * @param statistics 统计结果
   * @return 受影响行数
   */
  int upsert(DailyLearningStatistics statistics); // 按 (user_id, statistics_date) 幂等写入统计结果：存在则覆盖指标，不累加。
}
