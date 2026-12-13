/**
 * 文件说明：Redis 启动探测器，通过短期键的写入、读取、删除及 PING 检查连接，失败时记录告警并继续启动。
 */
package com.kaoyan.ai.infrastructure.cache;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.stereotype.Component;

/**
 * 启动时验证 Redis 连接与读写。
 *
 * <p>Redis 是可选的缓存依赖：连不上时只记录告警，应用继续按数据库启动，避免本机没开 Redis 就无法进入本地联调。
 * 启动日志中的 “Redis 连接成功” 是判断配置是否生效的直接依据。
 *
 * Redis 启动探测器，通过短期键的写入、读取、删除及 PING 检查连接，失败时记录告警并继续启动。
 * <p>主要协作依赖：{@code RedisCache cache}；{@code RedisProperties properties}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.cache", name = "redis-enabled", havingValue = "true")
public class RedisConnectivityCheck implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(RedisConnectivityCheck.class);
  private static final String PROBE_KEY = "health:startup";
  private static final Duration PROBE_TTL = Duration.ofSeconds(30);

  private final RedisCache cache;
  private final RedisProperties properties;

  /**
   * 创建RedisConnectivityCheck实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param cache Redis 查询缓存组件
   * @param properties 已绑定的 Redis 或服务连接配置
   */
  public RedisConnectivityCheck(RedisCache cache, RedisProperties properties) { // 初始化RedisConnectivityCheck，保存依赖或初始数据。
    this.cache = cache;
    this.properties = properties;
  }

  /**
   * 在启用缓存时检查 Redis 连接与实际读写，成功记录地址，失败只告警并允许应用继续启动。
   *
   * @param args 程序启动参数
   */
  @Override
  public void run(ApplicationArguments args) { // 在启用缓存时检查 Redis 连接与实际读写，成功记录地址，失败只告警并允许应用继续启动。
    String address = properties.getHost() + ":" + properties.getPort();
    try {
      log.info("Redis 连接成功：{}，PING={}，读写校验通过", address, probe());
    } catch (RuntimeException ex) {
      log.warn(
          "Redis 连接不可用（{}）：{}。缓存不参与核心业务，应用按数据库继续启动。",
          address,
          rootMessage(ex));
    }
  }

  /**
   * 写入、读回并删除一个短期探测键，确认不只是端口可连。
   * 写入短期随机探测值、读取比对并执行 PING，最终删除探测键，检查完整读写链路。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String probe() { // 写入、读回并删除一个短期探测键，确认不只是端口可连。
    String token = Long.toString(System.nanoTime());
    // 每次探测使用独立键：多实例同时启动时共用固定键会互相覆盖，导致“写入后读取不一致”的误报。
    String key = PROBE_KEY + ":" + token;
    cache.put(key, token, PROBE_TTL);
    try {
      String stored = cache.get(key).orElse("");
      if (!token.equals(stored)) throw new IllegalStateException("写入后读取的值不一致");
      return cache.ping();
    } finally {
      cache.delete(key);
    }
  }

  /**
   * 沿异常因果链定位根因，生成便于日志排查的简明错误描述。
   *
   * @param ex 待记录和归因的异常
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String rootMessage(Throwable ex) { // 沿异常因果链定位根因，生成便于日志排查的简明错误描述。
    Throwable root = ex;
    while (root.getCause() != null && root.getCause() != root) root = root.getCause();
    String message = root.getMessage();
    return root.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
  }
}
