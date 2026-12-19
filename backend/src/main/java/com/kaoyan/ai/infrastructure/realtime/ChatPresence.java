/**
 * 文件说明：站内消息的在线状态。
 */
package com.kaoyan.ai.infrastructure.realtime;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 站内消息的在线状态。
 * <p>每个用户一个 Redis 有序集合：成员为连接 ID，分值为该连接的过期时刻（毫秒）。上线、续期与离线都通过
 * Lua 脚本原子完成“先剪掉过期成员再增删”，因此多设备同时上线、异常掉线留下的僵尸成员都能被纠正；
 * 只有最后一个有效连接消失才算离线。Redis 不可用时退回本机内存，功能降级但不阻断聊天。</p>
 */
@Component
public class ChatPresence {
  private static final Logger log = LoggerFactory.getLogger(ChatPresence.class);
  private static final String KEY = "kaoyan-ai:chat:presence:";
  /** 单用户连接上限由 {@link ChatSessions} 的连接注册层负责；在线集合只反映真实登记过的连接。 */

  /**
   * 上线：清理过期成员、写入本连接、续期整个集合；返回 1 表示“由离线变为在线”。
   * <p>这里不再淘汰“超出上限”的成员：上限由连接注册层原子执行并关闭底层 WebSocket，
   * 在线集合只如实反映仍然存活的连接，不能替代表。</p>
   */
  private static final DefaultRedisScript<Long> JOIN = new DefaultRedisScript<>("""
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      local added = redis.call('ZADD', KEYS[1], ARGV[3], ARGV[2])
      local card = redis.call('ZCARD', KEYS[1])
      redis.call('PEXPIRE', KEYS[1], ARGV[4])
      if added == 1 and card == 1 then return 1 end
      return 0
      """, Long.class);

  /** 续期：清理过期成员并刷新本连接的过期时刻；已被淘汰/移除的连接不会被续期“复活”。 */
  private static final DefaultRedisScript<Long> TOUCH = new DefaultRedisScript<>("""
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      if redis.call('ZSCORE', KEYS[1], ARGV[2]) ~= false then
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[2])
      end
      redis.call('PEXPIRE', KEYS[1], ARGV[4])
      return redis.call('ZCARD', KEYS[1])
      """, Long.class);

  /** 离线：清理过期成员、移除本连接；返回剩余有效连接数。 */
  private static final DefaultRedisScript<Long> LEAVE = new DefaultRedisScript<>("""
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      redis.call('ZREM', KEYS[1], ARGV[2])
      local card = redis.call('ZCARD', KEYS[1])
      if card == 0 then redis.call('DEL', KEYS[1]) end
      return card
      """, Long.class);

  private final ObjectProvider<StringRedisTemplate> redis;
  private final ApplicationEventPublisher events;
  private final Map<String, Map<String, Long>> local = new ConcurrentHashMap<>();
  private final long ttlMs;

  /**
   * @param redis Redis 客户端；基础设施不可用时按本机内存处理
   * @param events 在线状态变化事件发布器，由实时网关转发给好友
   * @param ttlMs 单条连接的存活时长，超过且未续期即视为离线
   */
  // 步骤 1：保存 Redis 客户端、事件发布器和连接存活时长（app.realtime.presence-ttl-ms，默认 90 秒）。
  public ChatPresence(ObjectProvider<StringRedisTemplate> redis, ApplicationEventPublisher events,
      @Value("${app.realtime.presence-ttl-ms:90000}") long ttlMs) { // 初始化ChatPresence，保存依赖或初始数据。
    this.redis = redis;
    this.events = events;
    this.ttlMs = ttlMs;
  }

  /**
   * 登记一条连接。
   *
   * @param userId 用户 ID
   * @param connectionId 连接 ID
   */
  // 步骤 2：上线：用 Lua 先剪掉过期成员再写入本连接，返回 1 表示“这个人从离线变成在线”。Redis 不可用时改记本机内存，功能降级但不阻断聊天。
  public void join(String userId, String connectionId) { // 登记一条连接。
    long now = System.currentTimeMillis();
    long shared = run(JOIN, userId, connectionId, now + ttlMs, now);
    boolean firstLocal = localJoin(userId, connectionId, now);
    boolean online = shared >= 0 ? shared == 1L : firstLocal;
    if (online) events.publishEvent(new ChatSignals.PresenceChanged(userId, true));
  }

  /** 为已存在的连接续期；已被移除的连接不会被复活。 */
  // 步骤 3：续期：只刷新已经存在的成员，已经被移除/淘汰的连接不会被“复活”。
  public void refresh(String userId, String connectionId) { // 为已存在的连接续期。
    long now = System.currentTimeMillis();
    run(TOUCH, userId, connectionId, now + ttlMs, now);
    local.computeIfPresent(userId, (key, members) -> {
      synchronized (members) {
        if (members.containsKey(connectionId)) members.put(connectionId, now + ttlMs);
      }
      return members;
    });
  }

  /**
   * 注销一条连接；最后一个有效连接消失时发布离线事件。
   *
   * @param userId 用户 ID
   * @param connectionId 连接 ID
   */
  // 步骤 4：注销一条连接；剩余有效连接数为 0 才算真正离线，才发事件。
  public void leave(String userId, String connectionId) { // 注销一条连接。
    long now = System.currentTimeMillis();
    long shared = run(LEAVE, userId, connectionId, now + ttlMs, now);
    boolean lastLocal = localLeave(userId, connectionId);
    boolean offline = shared >= 0 ? shared == 0L : lastLocal;
    if (offline) events.publishEvent(new ChatSignals.PresenceChanged(userId, false));
  }

  /**
   * 判断用户当前是否在线。
   *
   * @param userId 用户 ID
   * @return 至少存在一个未过期的连接时为 true
   */
  // 步骤 5：判断是否在线：数 Redis 里“过期时间在现在之后”的成员；Redis 出错就退回本机状态。
  public boolean online(String userId) { // 判断用户当前是否在线。
    var template = redis.getIfAvailable();
    if (template != null) {
      try {
        Long count = template.opsForZSet().count(KEY + userId, System.currentTimeMillis(), Double.MAX_VALUE);
        return count != null && count > 0;
      } catch (RuntimeException error) {
        log.warn("在线状态读取失败，改用本机状态：{}", error.getMessage());
      }
    }
    return localOnline(userId);
  }

  /**
   * 批量读取在线状态，用于连接成功时向客户端下发好友快照。
   *
   * @param userIds 待查询的用户 ID
   * @return 用户 ID 到在线状态的映射，顺序与入参一致
   */
  // 步骤 6：批量版，连接成功后一次性下发好友在线快照时用。
  public Map<String, Boolean> onlineOf(Collection<String> userIds) { // 批量读取在线状态，用于连接成功时向客户端下发好友快照。
    var result = new LinkedHashMap<String, Boolean>();
    for (String userId : userIds) result.put(userId, online(userId));
    return result;
  }

  /** 本机兜底是否在线，供 Redis 故障与测试环境使用。 */
  // 步骤 7：本机兜底判断：先清掉过期成员，再看还有没有。
  public boolean localOnline(String userId) { // 本机兜底是否在线，供 Redis 故障与测试环境使用。
    var members = local.get(userId);
    if (members == null) return false;
    synchronized (members) {
      members.entrySet().removeIf(entry -> entry.getValue() <= System.currentTimeMillis());
      return !members.isEmpty();
    }
  }

  // 步骤 8：本机版本的上线登记，返回“这是不是该用户的第一条连接”。
  private boolean localJoin(String userId, String connectionId, long now) { // 在本地登记连接并续期，返回用户是否从离线转为在线。
    var members = local.computeIfAbsent(userId, key -> new java.util.HashMap<>());
    synchronized (members) {
      members.entrySet().removeIf(entry -> entry.getValue() <= now);
      boolean first = members.isEmpty();
      members.put(connectionId, now + ttlMs);
      return first;
    }
  }

  // 步骤 9：本机版本的注销，最后一个连接消失时返回 true。
  private boolean localLeave(String userId, String connectionId) { // 从本地移除连接并清理过期记录，返回用户是否已无在线连接。
    var members = local.get(userId);
    if (members == null) return true;
    synchronized (members) {
      members.remove(connectionId);
      members.entrySet().removeIf(entry -> entry.getValue() <= System.currentTimeMillis());
      if (!members.isEmpty()) return false;
    }
    local.remove(userId);
    return true;
  }

  // 步骤 10：统一执行 Redis 脚本；没有 Redis 或执行失败就返回 -1，让调用方按本机状态判断。
  private long run(DefaultRedisScript<Long> script, String userId, String connectionId, long expireAt, long now) { // 执行 Redis 在线状态脚本，Redis 不可用或执行失败时返回降级标记。
    var template = redis.getIfAvailable();
    if (template == null) return -1L;
    try {
      Long result = template.execute(script, java.util.List.of(KEY + userId),
          String.valueOf(now), connectionId, String.valueOf(expireAt), String.valueOf(ttlMs));
      return result == null ? -1L : result;
    } catch (RuntimeException error) {
      log.warn("在线状态写入失败，改用本机状态：{}", error.getMessage());
      return -1L;
    }
  }
}
