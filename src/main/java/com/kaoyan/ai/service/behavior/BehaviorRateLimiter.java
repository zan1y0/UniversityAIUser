/**
 * 文件说明：行为上报限流器，按用户限制每分钟批次数与每小时事件数，超限抛出 429。
 */
package com.kaoyan.ai.service.behavior;

import com.kaoyan.ai.common.ApiException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 行为上报限流：进程内固定窗口计数，单机部署足够，多实例部署时应换成 Redis 计数。
 *
 * <p>阈值与接口文档一致：单用户每分钟最多 60 批、每小时最多 6000 条事件。
 * 计数只在本进程有效，重启后清零，属于可接受的保护性限流。</p>
 */
@Component
public class BehaviorRateLimiter {
  /** 单用户每分钟最多批次。 */
  private static final int MAX_BATCHES_PER_MINUTE = 60;

  /** 单用户每小时最多事件。 */
  private static final int MAX_EVENTS_PER_HOUR = 6000;

  /** 计数表超过该规模时做一次过期清理，避免长期运行后无界增长。 */
  private static final int CLEANUP_THRESHOLD = 20000;

  private static final long MINUTE_MS = 60_000L;
  private static final long HOUR_MS = 3_600_000L;

  private final Map<String, Counter> counters = new ConcurrentHashMap<>();

  /**
   * 校验本次上报是否超限。
   *
   * @param user 当前登录用户
   * @param events 本批事件条数
   */
  public void check(String user, int events) {
    long now = System.currentTimeMillis();
    Counter counter = counters.computeIfAbsent(user, key -> new Counter(now));
    if (!counter.allow(now, events, MAX_BATCHES_PER_MINUTE, MAX_EVENTS_PER_HOUR))
      throw new ApiException(429, "RATE_LIMITED", "行为上报过于频繁，请稍后再试");
    if (counters.size() > CLEANUP_THRESHOLD) cleanup(now);
  }

  private void cleanup(long now) {
    counters.entrySet().removeIf(entry -> entry.getValue().idleMs(now) > HOUR_MS);
  }

  /** 每人两个固定窗口计数：分钟窗口记批次，小时窗口记事件。 */
  private static final class Counter {
    private long minuteStart;
    private int batches;
    private long hourStart;
    private int events;
    private long lastSeen;

    private Counter(long now) {
      this.minuteStart = now;
      this.hourStart = now;
      this.lastSeen = now;
    }

    private synchronized boolean allow(long now, int size, int maxBatches, int maxEvents) {
      lastSeen = now;
      if (now - minuteStart >= MINUTE_MS) {
        minuteStart = now;
        batches = 0;
      }
      if (now - hourStart >= HOUR_MS) {
        hourStart = now;
        events = 0;
      }
      if (batches + 1 > maxBatches || events + size > maxEvents) return false;
      batches++;
      events += size;
      return true;
    }

    private synchronized long idleMs(long now) {
      return now - lastSeen;
    }
  }
}
