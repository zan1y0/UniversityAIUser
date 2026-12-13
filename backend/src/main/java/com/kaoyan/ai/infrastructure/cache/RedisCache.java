/**
 * 文件说明：基础 Redis 字符串操作封装，统一应用键前缀，提供带过期时间的读写、删除与连接探测。
 */
package com.kaoyan.ai.infrastructure.cache;

import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis 缓存访问入口。
 *
 * <p>键统一加业务前缀，避免与同一 Redis 实例上的其他应用互相覆盖；值以字符串存取，复杂结构由调用方先序列化为
 * JSON。Redis 只作为可选缓存：连接失败时调用方应回退到数据库，不得把缓存当作唯一数据源，也不要在 Redis 中保存
 * 密码、Cookie、JWT 或学生隐私原文。
 *
 * 基础 Redis 字符串操作封装，统一应用键前缀，提供带过期时间的读写、删除与连接探测。
 * <p>主要协作依赖：{@code StringRedisTemplate redis}。</p>
 */
@Component
public class RedisCache {
  private final StringRedisTemplate redis;
  private final String prefix;

  /**
   * 创建RedisCache实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param redis Redis 字符串访问模板
   * @param prefix Redis 应用键前缀
   */
  public RedisCache(
      StringRedisTemplate redis, @Value("${app.cache.key-prefix:kaoyan-ai:}") String prefix) { // 初始化RedisCache，保存依赖或初始数据。
    this.redis = redis;
    this.prefix = prefix;
  }

  /**
   * 加上应用前缀后的完整键。
   * 将业务名称与配置的应用前缀拼接为完整 Redis 键。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String key(String name) { // 加上应用前缀后的完整键。
    return prefix + name;
  }

  /**
   * 将字符串值写入带应用前缀的 Redis 键，并设置调用方指定的有效期。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param value 待校验、转换或保存的值
   * @param ttl 缓存或锁的有效时间
   */
  public void put(String name, String value, Duration ttl) { // 将字符串值写入带应用前缀的 Redis 键，并设置调用方指定的有效期。
    redis.opsForValue().set(key(name), value, ttl);
  }

  /**
   * 读取带前缀的字符串缓存，键不存在时返回 Optional.empty。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<String> get(String name) { // 读取带前缀的字符串缓存，键不存在时返回 Optional.empty。
    return Optional.ofNullable(redis.opsForValue().get(key(name)));
  }

  /**
   * 删除带前缀的缓存键，并返回是否实际删除。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean delete(String name) { // 删除带前缀的缓存键，并返回是否实际删除。
    return Boolean.TRUE.equals(redis.delete(key(name)));
  }

  /**
   * 用于连通性检查；返回值正常为 PONG。
   * 执行 Redis PING，供启动探测和真实连接测试确认服务响应。最底层的字符串访问封装
   *
   * @return Redis 正常连接返回 PONG
   */
  public String ping() { // 用于连通性检查。
    return redis.execute((RedisCallback<String>) connection -> connection.ping());
  }
}
