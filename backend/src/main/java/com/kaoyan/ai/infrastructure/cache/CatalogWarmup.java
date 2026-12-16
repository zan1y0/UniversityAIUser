/**
 * 文件说明：公开目录缓存预热组件，启动后异步加载配置表，通过带续租的分布式锁协调多实例并定期重试。
 */
package com.kaoyan.ai.infrastructure.cache;

import com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer;
import com.kaoyan.ai.infrastructure.mybatis.interceptor.QueryCacheInterceptor;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 启动后预热公开只读数据。
 *
 * <p>放在 {@link ApplicationReadyEvent} 之后执行，确保 Flyway 迁移和 {@code LocalDataInitializer}
 * 的种子数据都已就绪；预热在独立线程里跑，不拖慢启动。预热失败只记日志，业务继续走数据库。
 *
 * 公开目录缓存预热组件，启动后异步加载配置表，通过带续租的分布式锁协调多实例并定期重试。
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogCache cache}；{@code List<String> tables}；{@code QueryCacheInterceptor queries}；{@code org.springframework.beans.factory.ObjectProvider<org.apache.ibatis.session.SqlSessionFactory> sessions}；{@code AtomicBoolean running}；{@code ScheduledExecutorService renewal}。</p>
 */
@Component
public class CatalogWarmup {
  private static final Logger log = LoggerFactory.getLogger(CatalogWarmup.class);

  private final RecordRepository db;
  private final CatalogCache cache;
  private final List<String> tables;
  private final QueryCacheInterceptor queries;
  private final org.springframework.beans.factory.ObjectProvider<org.apache.ibatis.session.SqlSessionFactory> sessions;
  private final AtomicBoolean running = new AtomicBoolean();
  private volatile long lastSuccess;
  private volatile boolean ready;
  private final long leaseMillis;
  private final ScheduledExecutorService renewal = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "warmup-lock-renewal"); t.setDaemon(true); return t;
  });

  /**
   * 创建CatalogWarmup实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param cache Redis 查询缓存组件
   * @param queries MyBatis 查询缓存拦截器
   * @param sessions 请求身份和会话辅助服务
   * @param warmupTables 需要预热的公共表名列表，使用逗号分隔
   * @param leaseMillis 预热锁租期，单位毫秒
   */
  public CatalogWarmup(
      RecordRepository db,
      CatalogCache cache,
      QueryCacheInterceptor queries,
      org.springframework.beans.factory.ObjectProvider<org.apache.ibatis.session.SqlSessionFactory> sessions,
      @Value("${app.cache.warmup-tables:}") String warmupTables,
      @Value("${app.cache.warmup-lock-millis:30000}") long leaseMillis) { // 初始化CatalogWarmup，保存依赖或初始数据。
    this.db = db;
    this.cache = cache;
    this.queries = queries;
    this.sessions = sessions;
    this.leaseMillis = Math.max(300, leaseMillis);
    this.tables =
        Arrays.stream(warmupTables.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
  }

  /**
   * 应用就绪后标记可以预热，并启动第一次预热检查，避免早于迁移及种子初始化。
   */
  @EventListener(ApplicationReadyEvent.class)
  public void schedule() { // 应用就绪后标记可以预热，并启动第一次预热检查，避免早于迁移及种子初始化。
    ready = true;
    retry();
  }

  /**
   * 定时检查预热条件和上次成功时间，防止本机重入，并在独立守护线程执行预热。
   * <p>调度触发：{@code fixedDelayString = "${app.cache.warmup-retry-millis:60000}"}。</p>
   */
  @Scheduled(fixedDelayString = "${app.cache.warmup-retry-millis:60000}")
  public void retry() { // 定时检查预热条件和上次成功时间，防止本机重入，并在独立守护线程执行预热。
    if (!ready) return;
    if (System.currentTimeMillis() - lastSuccess < 900_000 || running.get()) return;
    if (!cache.enabled()) {
      log.info("Redis 缓存已关闭（app.cache.redis-enabled=false），跳过预热");
      return;
    }
    if (tables.isEmpty()) {
      log.info("未配置预热表（app.cache.warmup-tables），跳过预热");
      return;
    }
    if (!running.compareAndSet(false, true)) return;
    Thread worker = new Thread(() -> { try { warm(); } finally { running.set(false); } }, "catalog-warmup");
    worker.setDaemon(true);
    worker.start();
  }

  /**
   * 探测 Redis、获取可续租的分布式锁，逐表预热；失锁时停止，完成或失败后取消续租并按持有者释放锁。
   */
  void warm() { // 探测 Redis、获取可续租的分布式锁，逐表预热。
    if (!cache.reachable()) {
      log.warn("Redis 不可用，本次跳过预热；业务继续直查数据库，Redis 恢复后自动重试");
      return;
    }
    Duration lease = Duration.ofMillis(leaseMillis);
    String lockKey = queries.warmupLockKey();
    String token = cache.tryLock(lockKey, lease);
    if (token == null) {
      log.info("已有实例正在预热同一份缓存，跳过本次预热");
      return;
    }
    AtomicBoolean owned = new AtomicBoolean(true);
    ScheduledFuture<?> watchdog = renewal.scheduleAtFixedRate(() -> {
      if (owned.get() && !cache.renewLock(lockKey, token, lease)) owned.set(false);
    }, leaseMillis / 3, leaseMillis / 3, TimeUnit.MILLISECONDS);
    long startedAt = System.currentTimeMillis();
    int written = 0;
    try {
      for (String table : tables) {
        if (!owned.get()) throw new IllegalStateException("预热锁已失效，停止预热");
        written += queries.warmTable(table, () -> db.list(table, "public"), sessions.getObject().getConfiguration(), owned::get);
        if (!owned.get()) throw new IllegalStateException("预热锁已失效，停止预热");
      }
      lastSuccess = System.currentTimeMillis();
      log.info(
          "缓存预热完成：{} 张表 / {} 个 key，耗时 {} ms",
          tables.size(),
          written,
          System.currentTimeMillis() - startedAt);
    } catch (Exception e) {
      log.warn("缓存预热失败，业务继续直查数据库：{}", e.getMessage());
    } finally {
      watchdog.cancel(false);
      cache.unlock(lockKey, token);
    }
  }
  /**
   * 应用关闭时停止预热锁续租线程池，释放后台线程资源。
   */
  @jakarta.annotation.PreDestroy
  public void shutdown() { // 应用关闭时停止预热锁续租线程池，释放后台线程资源。
     renewal.shutdownNow(); }
}
