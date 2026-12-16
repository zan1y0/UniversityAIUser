/**
 * 文件说明：每日学习统计的时区单元测试，用固定 Clock 验证 UTC 与 Asia/Shanghai 对同一瞬间的归日差异。
 */
package com.kaoyan.ai.service.analytics;

import com.kaoyan.ai.service.analytics.impl.LearningStatisticsServiceImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kaoyan.ai.config.LearningStatisticsProperties;
import com.kaoyan.ai.model.analytics.data.DailyLearningStatistics;
import com.kaoyan.ai.model.record.dto.projection.OwnerPayload;
import com.kaoyan.ai.mapper.analytics.LearningStatisticsMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 时区与跨日边界测试。
 *
 * <p>测试数据固定为 {@code 2026-12-09T16:30:00Z}：在 UTC 属于 12 月 9 日，
 * 在上海时区属于 12 月 10 日。用固定时钟验证“统计日期”完全由配置时区决定。</p>
 */
class LearningStatisticsTimeZoneTests {

  private static final String PAYLOAD =
      "{\"id\":\"attempt-tz\",\"createdAt\":\"2026-12-09T16:30:00Z\",\"submittedAt\":\"2026-12-09T16:30:00Z\",\"correct\":true}";

  @Test
  void utcClockCountsInstantOnUtcDay() { // 验证按 UTC 日期统计时间点。
    LearningStatisticsService service =
        service(Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC));

    DailyLearningStatistics stats = service.calculate("user-1", LocalDate.of(2026, 12, 9));

    assertEquals(1, stats.answeredCount());
    assertEquals(1, stats.correctCount());
    assertEquals(0, stats.wrongCount());
    assertEquals(0, stats.undeterminedCount());
    assertNotNull(stats.accuracyRate());
    assertEquals(0, new BigDecimal("100.00").compareTo(stats.accuracyRate()));
  }

  @Test
  void shanghaiClockCountsSameInstantOnNextDay() { // 验证相同时间点按上海时区计入次日。
    LearningStatisticsService service =
        service(Clock.fixed(Instant.parse("2026-12-10T04:00:00Z"), ZoneId.of("Asia/Shanghai")));

    DailyLearningStatistics onDecember9 =
        service.calculate("user-1", LocalDate.of(2026, 12, 9));
    DailyLearningStatistics onDecember10 =
        service.calculate("user-1", LocalDate.of(2026, 12, 10));

    assertEquals(0, onDecember9.answeredCount(), "上海时区下该瞬间已属于 12 月 10 日");
    assertEquals(1, onDecember10.answeredCount());
  }

  @Test
  void previousDayUsesConfiguredZone() { // 验证前一日边界使用配置的时区。
    Instant instant = Instant.parse("2026-12-09T16:30:00Z");

    assertEquals(
        LocalDate.of(2026, 12, 9),
        service(Clock.fixed(instant, ZoneId.of("Asia/Shanghai"))).previousDay());
    assertEquals(
        LocalDate.of(2026, 12, 8),
        service(Clock.fixed(instant, ZoneOffset.UTC)).previousDay());
  }

  private LearningStatisticsService service(Clock clock) { // 创建带指定时钟和时区的学习统计服务。
    LearningStatisticsMapper mapper = mock(LearningStatisticsMapper.class);
    when(mapper.findAttemptPayloads(anyList(), any(), any()))
        .thenReturn(List.of(new OwnerPayload("user-1", PAYLOAD)));
    when(mapper.findStudyEventPayloads(anyList(), any(), any())).thenReturn(List.of());
    return new LearningStatisticsServiceImpl(mapper, new LearningStatisticsProperties(), clock);
  }
}
