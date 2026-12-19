/**
 * 文件说明：Redis 查询缓存访问层，提供字符串读写、Pipeline 批量写入、缓存版本、预热锁与故障降级。
 */
package com.kaoyan.ai.infrastructure.cache;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Component;

/**
 * 业务查询缓存与预热租约的 Redis 访问层。
 *
 * <p>Redis 只承担读加速：写路径仍由数据库事务、乐观锁和幂等表保证一致性。 连不上 Redis 时自动降级为直查数据库（30 秒窗口），既不影响启动，也不影响业务正确性。
 *
 * Redis 查询缓存访问层，提供字符串读写、Pipeline 批量写入、缓存版本、预热锁与故障降级。
 * <p>主要协作依赖：{@code StringRedisTemplate redis}。</p>
 */
@Component
public class CatalogCache {
  private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);
  private static final Duration DEGRADE_WINDOW = Duration.ofSeconds(30);

  private final StringRedisTemplate redis;
  private final boolean enabled;
  private final long ttlSeconds;
  private volatile long degradedUntil;
  private volatile boolean recoveryRequired;

  /**
   * 创建CatalogCache实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param redis Redis 字符串访问模板
   * @param enabled 功能开关
   * @param ttlSeconds 缓存有效期秒数
   */
  public CatalogCache(
      StringRedisTemplate redis,
      @Value("${app.cache.redis-enabled:true}") boolean enabled,
      @Value("${app.cache.ttl-seconds:1800}") long ttlSeconds) { // 初始化CatalogCache，保存依赖或初始数据。
    this.redis = redis;
    this.enabled = enabled;
    this.ttlSeconds = ttlSeconds;
  }

  /**
   * 返回 Redis 查询缓存总开关，供查询及预热流程判断是否启用。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean enabled() { // 返回 Redis 查询缓存总开关，供查询及预热流程判断是否启用。
    return enabled;
  }

  /**
   * 预热前探活：Redis 没起时给出一条明确日志，而不是让业务侧误判。
   * 在未处于降级窗口时执行 PING；失败进入降级，供预热决定是否继续。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean reachable() { // 预热前探活：Redis 没起时给出一条明确日志，而不是让业务侧误判。
    if (!usable()) return false;
    try {
      redis.execute((RedisCallback<String>) connection -> connection.ping());
      return true;
    } catch (RuntimeException e) {
      degrade("探活", e);
      return false;
    }
  }

  /**
   * 检查开关已开启且当前时间已超过故障降级窗口。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean usable() { // 检查开关已开启且当前时间已超过故障降级窗口。
    return enabled && System.currentTimeMillis() >= degradedUntil;
  }

  /**
   * 预热用：一次 pipeline 写入一批 key，避免逐条往返。
   * 使用 Redis Pipeline 批量写入缓存键及统一 TTL，减少预热时的网络往返。
   *
   * @param entries 准备批量写入 Redis 的键与 JSON 字符串集合
   */
  public void putAll(Map<String, String> entries) { // 预热用：一次 pipeline 写入一批 key，避免逐条往返。
    if (!usable() || entries.isEmpty()) return;
    try {
      redis.executePipelined(
          (RedisCallback<Object>)
              connection -> {
                var serializer = redis.getStringSerializer();
                var expiration = Expiration.seconds(ttlSeconds);
                entries.forEach(
                    (key, value) ->
                        connection
                            .stringCommands()
                            .set(
                                serializer.serialize(key),
                                serializer.serialize(value),
                                expiration,
                                SetOption.upsert()));
                return null;
              });
    } catch (RuntimeException e) {
      degrade("批量写入", e);
    }
  }

  /**
   * 随机令牌标识持有者；只有相同令牌能续租和解锁。
   * 通过带 TTL 的 SET NX 争抢预热锁，成功返回随机持有者令牌，失败或不可用返回 null。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @param ttl 缓存或锁的有效时间
   * @return 成功持锁时返回随机令牌；锁已被占用或 Redis 不可用时返回 null
   */
  public String tryLock(String key, Duration ttl) { // 随机令牌标识持有者。
    if (!usable()) return null;
    String token = UUID.randomUUID().toString();
    try {
      return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl)) ? token : null;
    } catch (RuntimeException e) { degrade("加锁", e); return null; }
  }

  /**
   * 通过 Lua 原子核对持有者令牌并延长锁 TTL，防止续租其他实例持有的锁。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @param token 本实例争抢预热锁成功时得到的随机持有者令牌
   * @param ttl 缓存或锁的有效时间
   * @return 仅当锁仍属于当前令牌且续租成功时为 true
   */
  public boolean renewLock(String key, String token, Duration ttl) { // 通过 Lua 原子核对持有者令牌并延长锁 TTL，防止续租其他实例持有的锁。
    return lockScript(key, token, "return redis.call('pexpire', KEYS[1], ARGV[2])", Long.toString(ttl.toMillis()));
  }

  /**
   * 仅在 Redis 中锁值匹配当前持有者令牌时删除锁，防止误删他人锁。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @param token 本实例争抢预热锁成功时得到的随机持有者令牌
   */
  public void unlock(String key, String token) { // 仅在 Redis 中锁值匹配当前持有者令牌时删除锁，防止误删他人锁。
    lockScript(key, token, "return redis.call('del', KEYS[1])", "0");
  }

  /**
   * 执行锁持有者比较及续期或释放 Lua 脚本，捕获连接错误并进入降级。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @param token 本实例争抢预热锁成功时得到的随机持有者令牌
   * @param action 在持有者匹配后执行的 Lua 操作片段，内容为续期或删除锁
   * @param ttl 供 Lua 使用的毫秒 TTL 文本；释放锁分支不使用其数值
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean lockScript(String key, String token, String action, String ttl) { // 执行锁持有者比较及续期或释放 Lua 脚本，捕获连接错误并进入降级。
    if (!enabled || token == null) return false;
    try {
      var script = new DefaultRedisScript<Long>(
          "if redis.call('get', KEYS[1]) == ARGV[1] then " + action + " else return 0 end", Long.class);
      return Long.valueOf(1).equals(redis.execute(script, java.util.List.of(key), token, ttl));
    } catch (RuntimeException e) { degrade("锁操作", e); return false; }
  }

  /**
   * 读取或初始化命名空间版本；Redis 故障恢复后先换新版本，避免复用故障期间遗留的旧缓存。
   *
   * @param namespace 当前数据库查询缓存命名空间
   * @return 当前命名空间的版本 UUID；处于降级或连接失败时为空 Optional
   */
  public synchronized Optional<String> queryRevision(String namespace) { // 读取或初始化命名空间版本。
    if (!usable()) return Optional.empty();
    try {
      if (recoveryRequired) {
        // 本实例在 Redis 故障时可能遗漏写失效，恢复后先切换版本。
        redis.opsForValue().set(namespace + "revision", UUID.randomUUID().toString());
        recoveryRequired = false;
      }
      redis.opsForValue().setIfAbsent(namespace + "revision", UUID.randomUUID().toString());
      return Optional.ofNullable(redis.opsForValue().get(namespace + "revision"));
    } catch (RuntimeException e) { degrade("查询版本", e); return Optional.empty(); }
  }

  /**
   * 用新 UUID 替换查询版本，后续查询不再命中旧版本缓存，旧键由 TTL 回收。
   *
   * @param namespace 当前数据库查询缓存命名空间
   */
  public synchronized void invalidateQueries(String namespace) { // 用新 UUID 替换查询版本，后续查询不再命中旧版本缓存，旧键由 TTL 回收。
    if (!enabled) return;
    try { redis.opsForValue().set(namespace + "revision", UUID.randomUUID().toString()); }
    catch (RuntimeException e) { degrade("查询失效", e); }
  }

  /**
   * 读取字符串缓存，未命中或 Redis 不可用时返回空值，由上层回源数据库。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @return 缓存字符串；未命中、降级或 Redis 不可用时为空 Optional
   */
  public Optional<String> read(String key) { // 读取字符串缓存，未命中或 Redis 不可用时返回空值，由上层回源数据库。
    if (!usable()) return Optional.empty();
    try {
      return Optional.ofNullable(redis.opsForValue().get(key));
    } catch (RuntimeException e) {
      degrade("读取", e);
      return Optional.empty();
    }
  }

  /**
   * 写入 JSON 字符串缓存并设置默认 TTL，连接失败时记录告警而不改变业务结果。
   *
   * @param key 完整 Redis 缓存键或预热锁键，由调用方提供命名空间
   * @param json JSON 序列化器或已序列化正文
   */
  //回填redis
  public void write(String key, String json) { // 写入 JSON 字符串缓存并设置默认 TTL，连接失败时记录告警而不改变业务结果。
    if (!usable()) return;
    try {
      redis.opsForValue().set(key, json, Duration.ofSeconds(ttlSeconds));
    } catch (RuntimeException e) {
      degrade("写入", e);
    }
  }

  /**
   * 记录缓存故障并进入 30 秒直查数据库窗口，同时标记恢复时需要切换版本。
   *
   * @param operation 业务操作标识
   * @param cause 触发当前失败的底层异常
   */
  private void degrade(String operation, RuntimeException cause) { // 记录缓存故障并进入 30 秒直查数据库窗口，同时标记恢复时需要切换版本。
    recoveryRequired = true;
    degradedUntil = System.currentTimeMillis() + DEGRADE_WINDOW.toMillis();
    log.warn(
        "Redis {}失败，{} 秒内降级为直查数据库：{}",
        operation,
        DEGRADE_WINDOW.toSeconds(),
        cause.getMessage());
  }
}
