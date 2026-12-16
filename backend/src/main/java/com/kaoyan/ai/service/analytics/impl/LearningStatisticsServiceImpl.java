/**
 * 文件说明：每日学习统计业务服务，负责候选用户分页、按日聚合答题与学习事件、
 * 幂等写入统计结果，以及定时任务执行记录的抢占、收尾和失败重跑。
 */
package com.kaoyan.ai.service.analytics.impl;

import com.kaoyan.ai.service.analytics.LearningStatisticsService;
import com.kaoyan.ai.service.analytics.AnalyticsService;

import com.kaoyan.ai.model.analytics.data.LearningStatisticsRun;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.config.LearningStatisticsProperties;
import com.kaoyan.ai.model.analytics.data.DailyLearningStatistics;
import com.kaoyan.ai.model.record.dto.projection.OwnerPayload;
import com.kaoyan.ai.mapper.analytics.LearningStatisticsMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 每日学习统计业务服务。
 *
 * <p>统计口径与 {@link AnalyticsService} 的现有学习统计保持一致：</p>
 * <ul>
 *   <li>学习时长复用 {@code study_events.payload.event.startAt/endAt} 的区间并集，重叠部分只算一次；</li>
 *   <li>答题数复用 {@code attempts} 每次提交一条记录的业务定义；</li>
 *   <li>正确/错误只认 {@code payload.correct} 为布尔值的记录，缺失或非布尔值单列为“未判分”，
 *       不进入正确率分母；</li>
 *   <li>正确率 = 正确数 / (正确数 + 错误数) × 100%，分母为 0 时存 {@code null}。</li>
 * </ul>
 *
 * <p>幂等与并发：{@code daily_learning_statistics} 以 {@code (user_id, statistics_date)}
 * 唯一键做 upsert；{@code scheduled_task_runs} 以 {@code (task_name, run_date)} 主键原子抢占。
 * 单实例部署时后者的作用只是防止同日人工重复执行；多实例部署时它天然阻止两个实例同时跑同一天。
 * 进程崩溃留下的 RUNNING 记录超过 {@code stale-run-minutes} 后可被下一次执行接管。</p>
 *
 * <p>性能：候选用户用 {@code (owner_id, created_at)} 索引做 UNION 去重 + keyset 分页；
 * 每一批用户只发 2 条 {@code owner_id IN (...)} 查询，按 owner 分组后在 Java 中精确归日，
 * 没有逐用户查询造成的 N+1。由于 payload 是 LONGTEXT 且 H2 不支持 {@code JSON_EXTRACT}，
 * JSON 内时间的精确归日放在 Java 中完成，SQL 只负责索引范围过滤。</p>
 */
@Service("learningStatisticsService")
public class LearningStatisticsServiceImpl implements LearningStatisticsService {

  

  private static final String STATUS_SUCCESS = "SUCCESS";
  private static final String STATUS_FAILED = "FAILED";
  private static final int MAX_FAILURE_REASON_LENGTH = 500;
  private static final long MILLIS_PER_MINUTE = 60_000L;
  private static final Logger log = LoggerFactory.getLogger(LearningStatisticsService.class);

  private final LearningStatisticsMapper mapper;
  private final LearningStatisticsProperties properties;
  private final Clock clock;

  /**
   * 创建每日学习统计服务。
   *
   * @param mapper 统计持久化接口
   * @param properties 每日学习统计配置
   * @param clock 任务专用时钟（由配置时区决定）
   */
  public LearningStatisticsServiceImpl(
      LearningStatisticsMapper mapper, LearningStatisticsProperties properties, Clock clock) { // 初始化LearningStatisticsService，保存依赖或初始数据。
    this.mapper = mapper;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * 返回按任务时区计算的“前一天”。
   *
   * @return 昨天（任务时区）
   */
  public LocalDate previousDay() { // 返回按任务时区计算的“前一天”。
    return LocalDate.now(clock).minusDays(1);
  }

  /**
   * 统计指定自然日的数据。
   *
   * <p>同一日期已有 SUCCESS 记录时直接跳过；FAILED 记录允许重跑；RUNNING 记录超过
   * 配置的僵死阈值后允许接管。单用户失败不会终止整批，最终执行状态会标记为 FAILED，
   * 便于修复数据后按同一天重跑。</p>
   *
   * @param date 统计日期（按任务时区解释的自然日）
   * @return 本次执行结果摘要
   */
  public LearningStatisticsRun run(LocalDate date) { // 统计指定自然日的数据。
    Objects.requireNonNull(date, "统计日期不能为空");
    LocalDate today = LocalDate.now(clock);
    if (date.isAfter(today)) {
      throw new IllegalArgumentException("统计日期不能晚于当前日期：" + date + "（今天 " + today + "）");
    }
    long startedNanos = System.nanoTime();
    String token = UUID.randomUUID().toString();
    if (!claim(date, token)) {
      long duration = elapsedMillis(startedNanos);
      log.warn("每日学习统计任务跳过：统计日期={}，该日期已有成功记录或另一实例正在执行", date);
      return new LearningStatisticsRun(
          date, "SKIPPED", false, 0, 0, 0, duration, "已有成功记录或另一实例正在执行");
    }

    ZoneId zone = clock.getZone();
    Instant from = date.atStartOfDay(zone).toInstant();
    Instant to = date.plusDays(1).atStartOfDay(zone).toInstant();
    Timestamp dbFrom = Timestamp.from(from.minus(Duration.ofDays(1)));
    Timestamp dbTo = Timestamp.from(to.plus(Duration.ofDays(1)));
    int batchSize = batchSize();
    log.info(
        "每日学习统计任务开始：统计日期={}，时区={}，触发时间={}，批次大小={}",
        date,
        zone,
        ZonedDateTime.now(clock),
        batchSize);

    int processed = 0;
    int succeeded = 0;
    int failed = 0;
    String firstFailure = null;
    String after = "";
    try {
      while (true) {
        List<String> userIds = mapper.findCandidateUserIds(dbFrom, dbTo, after, batchSize);
        if (userIds == null || userIds.isEmpty()) {
          break;
        }
        Map<String, List<String>> attemptPayloads =
            groupByOwner(mapper.findAttemptPayloads(userIds, dbFrom, dbTo));
        Map<String, List<String>> eventPayloads =
            groupByOwner(mapper.findStudyEventPayloads(userIds, dbFrom, dbTo));
        for (String userId : userIds) {
          processed++;
          try {
            upsertWithRetry(
                calculate(
                    userId,
                    date,
                    from,
                    to,
                    attemptPayloads.getOrDefault(userId, List.of()),
                    eventPayloads.getOrDefault(userId, List.of())));
            succeeded++;
          } catch (RuntimeException error) {
            failed++;
            if (firstFailure == null) {
              firstFailure = userId + ": " + rootMessage(error);
            }
            log.error(
                "每日学习统计单用户处理失败：统计日期={}，用户={}，批次起点={}",
                date,
                userId,
                after,
                error);
          }
        }
        after = userIds.get(userIds.size() - 1);
        if (userIds.size() < batchSize) {
          break;
        }
      }

      String status = failed == 0 ? STATUS_SUCCESS : STATUS_FAILED;
      String reason = failed == 0 ? null : truncate("失败用户数=" + failed + "；首个失败：" + firstFailure);
      finish(date, token, status, processed, succeeded, failed, reason);
      long duration = elapsedMillis(startedNanos);
      if (failed == 0) {
        log.info(
            "每日学习统计任务结束：统计日期={}，状态={}，总处理用户数={}，成功用户数={}，失败用户数={}，总耗时={}ms",
            date,
            status,
            processed,
            succeeded,
            failed,
            duration);
      } else {
        log.error(
            "每日学习统计任务结束但存在失败：统计日期={}，状态={}，总处理用户数={}，成功用户数={}，失败用户数={}，总耗时={}ms，原因={}",
            date,
            status,
            processed,
            succeeded,
            failed,
            duration,
            reason);
      }
      return new LearningStatisticsRun(
          date, status, true, processed, succeeded, failed, duration, reason);
    } catch (RuntimeException error) {
      long duration = elapsedMillis(startedNanos);
      String reason = truncate("任务异常：" + rootMessage(error));
      try {
        finish(date, token, STATUS_FAILED, processed, succeeded, failed, reason);
      } catch (RuntimeException finishError) {
        error.addSuppressed(finishError);
      }
      log.error(
          "每日学习统计任务异常终止：统计日期={}，已处理用户数={}，成功用户数={}，失败用户数={}，总耗时={}ms",
          date,
          processed,
          succeeded,
          failed,
          duration,
          error);
      throw error;
    }
  }

  /**
   * 计算单个用户某天的统计结果，不写库。
   *
   * <p>包级可见，便于用固定时钟做时区/跨日边界的单元测试。</p>
   *
   * @param userId 用户 ID
   * @param date 统计日期
   * @return 统计结果（createdAt/updatedAt 为 null，由数据库维护）
   */
  public DailyLearningStatistics calculate(String userId, LocalDate date) { // 计算单个用户某天的统计结果，不写库。
    ZoneId zone = clock.getZone();
    Instant from = date.atStartOfDay(zone).toInstant();
    Instant to = date.plusDays(1).atStartOfDay(zone).toInstant();
    Timestamp dbFrom = Timestamp.from(from.minus(Duration.ofDays(1)));
    Timestamp dbTo = Timestamp.from(to.plus(Duration.ofDays(1)));
    List<String> attemptPayloads =
        mapper.findAttemptPayloads(List.of(userId), dbFrom, dbTo).stream()
            .map(OwnerPayload::payload)
            .toList();
    List<String> eventPayloads =
        mapper.findStudyEventPayloads(List.of(userId), dbFrom, dbTo).stream()
            .map(OwnerPayload::payload)
            .toList();
    return calculate(userId, date, from, to, attemptPayloads, eventPayloads);
  }

  /**
   * 按精确的 [from, to) 区间计算单个用户某天的统计结果。
   */
  private DailyLearningStatistics calculate(
      String userId,
      LocalDate date,
      Instant from,
      Instant to,
      List<String> attemptPayloads,
      List<String> eventPayloads) { // 按精确的 [from, to) 区间计算单个用户某天的统计结果。
    int answered = 0;
    int correct = 0;
    int wrong = 0;
    int undetermined = 0;
    for (String payload : attemptPayloads) {
      JsonNode node = Jsons.parse(payload);
      Instant createdAt = attemptInstant(node, userId);
      if (createdAt.isBefore(from) || !createdAt.isBefore(to)) {
        continue;
      }
      answered++;
      JsonNode correctNode = node.get("correct");
      if (correctNode != null && correctNode.isBoolean()) {
        if (correctNode.booleanValue()) {
          correct++;
        } else {
          wrong++;
        }
      } else {
        undetermined++;
      }
    }

    long studyMillis = studyMillis(userId, from, to, eventPayloads);
    BigDecimal studyMinutes =
        BigDecimal.valueOf(studyMillis)
            .divide(BigDecimal.valueOf(MILLIS_PER_MINUTE), 4, RoundingMode.HALF_UP);
    int graded = correct + wrong;
    BigDecimal accuracyRate =
        graded == 0
            ? null
            : BigDecimal.valueOf(correct)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(graded), 2, RoundingMode.HALF_UP);

    return new DailyLearningStatistics(
        userId,
        date,
        studyMinutes,
        answered,
        correct,
        wrong,
        undetermined,
        accuracyRate,
        null,
        null);
  }

  /**
   * 计算学习事件在 [from, to) 内的并集毫秒数，重叠区间只计一次。
   */
  private long studyMillis(
      String userId, Instant from, Instant to, List<String> eventPayloads) { // 计算学习事件在 [from, to) 内的并集毫秒数，重叠区间只计一次。
    List<long[]> intervals = new ArrayList<>();
    for (String payload : eventPayloads) {
      JsonNode node = Jsons.parse(payload);
      JsonNode event = node.path("event");
      Instant start = requiredInstant(event, "startAt", "学习事件", userId);
      Instant end = requiredInstant(event, "endAt", "学习事件", userId);
      if (!end.isAfter(start)) {
        log.warn(
            "学习事件时间区间无效，已跳过：用户={}，记录={}，start={}，end={}",
            userId,
            node.path("id").asText(""),
            start,
            end);
        continue;
      }
      long intervalStart = Math.max(from.toEpochMilli(), start.toEpochMilli());
      long intervalEnd = Math.min(to.toEpochMilli(), end.toEpochMilli());
      if (intervalStart < intervalEnd) {
        intervals.add(new long[] {intervalStart, intervalEnd});
      }
    }
    intervals.sort(Comparator.comparingLong(interval -> interval[0]));
    long total = 0;
    long[] current = null;
    for (long[] interval : intervals) {
      if (current == null) {
        current = interval.clone();
      } else if (interval[0] > current[1]) {
        total += current[1] - current[0];
        current = interval.clone();
      } else {
        current[1] = Math.max(current[1], interval[1]);
      }
    }
    if (current != null) {
      total += current[1] - current[0];
    }
    return total;
  }

  /**
   * 答题记录归日时间：优先 payload.createdAt，缺失时回退 submittedAt。
   */
  private Instant attemptInstant(JsonNode node, String userId) { // 答题记录归日时间：优先 payload.createdAt，缺失时回退 submittedAt。
    Instant createdAt = optionalInstant(node, "createdAt", "答题记录", userId);
    if (createdAt != null) {
      return createdAt;
    }
    Instant submittedAt = optionalInstant(node, "submittedAt", "答题记录", userId);
    if (submittedAt != null) {
      return submittedAt;
    }
    throw new IllegalStateException("答题记录缺少 createdAt/submittedAt，用户=" + userId);
  }

  private Instant requiredInstant(JsonNode node, String field, String kind, String userId) { // 读取必需的时间值，缺失或格式错误时拒绝统计。
    Instant value = optionalInstant(node, field, kind, userId);
    if (value == null) {
      throw new IllegalStateException(kind + "缺少字段 " + field + "，用户=" + userId);
    }
    return value;
  }

  private Instant optionalInstant(JsonNode node, String field, String kind, String userId) { // 读取可选的时间值。
    JsonNode value = node.get(field);
    if (value == null || value.isNull() || value.asText("").isBlank()) {
      return null;
    }
    try {
      return Instant.parse(value.asText());
    } catch (DateTimeParseException error) {
      throw new IllegalStateException(
          kind + "字段 " + field + " 不是合法 ISO-8601 时间，用户=" + userId + "，值=" + value.asText(),
          error);
    }
  }

  /**
   * 抢占某天的执行权。主键冲突时尝试接管 FAILED 或超时 RUNNING 的记录。
   */
  private boolean claim(LocalDate date, String token) { // 抢占某天的执行权。
    try {
      return mapper.insertRun(TASK_NAME, date, token) == 1;
    } catch (DuplicateKeyException duplicate) {
      long staleMinutes = Math.max(0, properties.getStaleRunMinutes());
      Timestamp staleBefore = Timestamp.from(clock.instant().minus(Duration.ofMinutes(staleMinutes)));
      return mapper.reclaimStaleRun(TASK_NAME, date, token, staleBefore) == 1;
    }
  }

  private void finish(
      LocalDate date,
      String token,
      String status,
      int processed,
      int succeeded,
      int failed,
      String reason) { // 写入本轮学习统计任务的执行结果。
    int rows =
        mapper.finishRun(TASK_NAME, date, token, status, processed, succeeded, failed, reason);
    if (rows != 1) {
      log.warn(
          "每日学习统计执行结果未写回：统计日期={}，令牌={}，更新行数={}（可能已被新执行接管）",
          date,
          token,
          rows);
    }
  }

  /**
   * 单用户写入重试；只重试当前用户的 upsert，不重跑整批。
   */
  private void upsertWithRetry(DailyLearningStatistics statistics) { // 单用户写入重试。
    int retries = Math.max(0, properties.getRetryAttempts());
    RuntimeException last = null;
    for (int attempt = 0; attempt <= retries; attempt++) {
      try {
        mapper.upsert(statistics);
        return;
      } catch (RuntimeException error) {
        last = error;
        if (attempt == retries) {
          break;
        }
        long backoff = Math.max(0, properties.getRetryBackoffMillis()) * (attempt + 1);
        log.warn(
            "每日学习统计用户写入重试：用户={}，第{}/{}次重试，退避={}ms，原因={}",
            statistics.userId(),
            attempt + 1,
            retries,
            backoff,
            rootMessage(error));
        sleep(backoff);
      }
    }
    throw last;
  }

  private void sleep(long millis) { // 等待重试间隔并处理中断。
    try {
      Thread.sleep(millis);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("每日学习统计重试被中断", error);
    }
  }

  private int batchSize() { // 返回学习统计使用的有效批次大小。
    return Math.min(1000, Math.max(1, properties.getBatchSize()));
  }

  /**
   * 把批量查询结果按 owner 分组，保持 SQL 返回顺序，供单用户精确归日。
   */
  private static Map<String, List<String>> groupByOwner(List<OwnerPayload> rows) { // 把批量查询结果按 owner 分组，保持 SQL 返回顺序，供单用户精确归日。
    Map<String, List<String>> grouped = new HashMap<>();
    if (rows == null) {
      return grouped;
    }
    for (OwnerPayload row : rows) {
      grouped.computeIfAbsent(row.ownerId(), key -> new ArrayList<>()).add(row.payload());
    }
    return grouped;
  }

  private static long elapsedMillis(long startedNanos) { // 计算统计任务已经运行的毫秒数。
    return (System.nanoTime() - startedNanos) / 1_000_000L;
  }

  private static String truncate(String value) { // 截断过长的统计错误信息。
    if (value == null) {
      return null;
    }
    return value.length() <= MAX_FAILURE_REASON_LENGTH
        ? value
        : value.substring(0, MAX_FAILURE_REASON_LENGTH);
  }

  private static String rootMessage(Throwable error) { // 提取根本异常的错误消息。
    Throwable cursor = error;
    while (cursor.getCause() != null && cursor.getCause() != cursor) {
      cursor = cursor.getCause();
    }
    String message = cursor.getMessage();
    return message == null || message.isBlank() ? cursor.getClass().getSimpleName() : message;
  }
}
