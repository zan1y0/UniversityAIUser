/**
 * 文件说明：Redis 键前缀、真实读写及分布式锁持有者校验的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Redis 真实连接测试：本机未启动 Redis 时跳过，其余测试仍只用 H2，不依赖外部服务。
 * Redis 键前缀、真实读写及分布式锁持有者校验的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code RedisCache cache}；{@code org.springframework.data.redis.core.StringRedisTemplate redis}。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:rediscache;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.seed-local=false"
    })
class RedisCacheTests {
  @Autowired private RedisCache cache;
  @Autowired private org.springframework.data.redis.core.StringRedisTemplate redis;

  /**
   * 验证锁只允许持有者续期和解锁。
   */
  @Test
  void 锁只允许持有者续期和解锁() { // 验证锁只允许持有者续期和解锁。
    Assumptions.assumeTrue(redisUsable(), "本机 Redis 不可用，跳过真实锁测试");
    CatalogCache catalog = new CatalogCache(redis, true, 60);
    String key = "test:lease:" + java.util.UUID.randomUUID();
    try {
      // 租约 TTL 取 10 秒而不是 1 秒：断言链在慢机器/并发测试下可能超过 1 秒导致锁自然过期，
      // 那是调度抖动而非锁语义错误，测试应验证“非持有者不能续期/解锁”，不验证毫秒级精度。
      String token = catalog.tryLock(key, Duration.ofSeconds(10));
      org.junit.jupiter.api.Assertions.assertNotNull(token);
      org.junit.jupiter.api.Assertions.assertNull(catalog.tryLock(key, Duration.ofSeconds(10)));
      org.junit.jupiter.api.Assertions.assertFalse(catalog.renewLock(key, "other-owner", Duration.ofSeconds(5)));
      catalog.unlock(key, "other-owner");
      assertEquals(token, redis.opsForValue().get(key));
      assertTrue(catalog.renewLock(key, token, Duration.ofSeconds(5)));
      assertTrue(redis.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS) > 3000);
      catalog.unlock(key, token);
      org.junit.jupiter.api.Assertions.assertNull(redis.opsForValue().get(key));
    } finally { redis.delete(key); }
  }

  /**
   * 验证基础 Redis 键带应用前缀以隔离其他应用。
   */
  @Test
  void keysCarryApplicationPrefix() { // 验证基础 Redis 键带应用前缀以隔离其他应用。
    assertTrue(cache.key("session:1").startsWith("kaoyan-ai:"));
  }

  /**
   * 验证真实 Redis 的写入、读取和删除可完成往返校验。
   */
  @Test
  void setGetDeleteRoundTripOnLiveRedis() { // 验证真实 Redis 的写入、读取和删除可完成往返校验。
    Assumptions.assumeTrue(redisUsable(), "本机未启动 Redis 或未配置密码，跳过真实连接测试");
    String name = "test:cache:" + System.nanoTime();
    String value = "value-" + name;
    cache.put(name, value, Duration.ofSeconds(30));
    assertEquals(value, cache.get(name).orElseThrow());
    assertTrue(cache.delete(name));
    assertTrue(cache.get(name).isEmpty());
  }

  /**
   * 端口可连还不够：密码不对时 PING 会抛异常，此时跳过而不是让测试失败。
   * 探测真实 Redis 连接，作为是否运行真实读写用例的前置条件。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean redisUsable() { // 端口可连还不够：密码不对时 PING 会抛异常，此时跳过而不是让测试失败。
    try {
      cache.ping();
      return true;
    } catch (RuntimeException ex) {
      return false;
    }
  }
}
