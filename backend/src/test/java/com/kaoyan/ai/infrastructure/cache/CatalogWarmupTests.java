/**
 * 文件说明：缓存预热锁续租、锁释放和失锁停止行为的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.cache;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.infrastructure.mybatis.interceptor.QueryCacheInterceptor;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.time.Duration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 缓存预热锁续租、锁释放和失锁停止行为的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 */
class CatalogWarmupTests {
  /**
   * 验证长时间预热自动续租完成后按持有者释放。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @SuppressWarnings("unchecked")
  @Test void 长时间预热自动续租完成后按持有者释放() throws Exception { // 验证长时间预热自动续租完成后按持有者释放。
    var cache = mock(CatalogCache.class);
    var queries = mock(QueryCacheInterceptor.class);
    var sessions = (ObjectProvider<SqlSessionFactory>) mock(ObjectProvider.class);
    var factory = mock(SqlSessionFactory.class);
    when(sessions.getObject()).thenReturn(factory);
    when(cache.reachable()).thenReturn(true);
    when(queries.warmupLockKey()).thenReturn("test:lock");
    when(cache.tryLock(eq("test:lock"), any())).thenReturn("holder");
    when(cache.renewLock(eq("test:lock"), eq("holder"), any())).thenReturn(true);
    when(queries.warmTable(eq("notices"), any(), any(), any())).thenAnswer(call -> { Thread.sleep(450); return 10; });
    var warmup = new CatalogWarmup(mock(RecordRepository.class), cache, queries, sessions, "notices", 300);
    try {
      warmup.warm();
      verify(cache, atLeast(2)).renewLock("test:lock", "holder", Duration.ofMillis(300));
      verify(cache).unlock("test:lock", "holder");
    } finally { warmup.shutdown(); }
  }

  /**
   * 验证失去锁后停止后续预热表。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @SuppressWarnings("unchecked")
  @Test void 失去锁后停止后续预热表() throws Exception { // 验证失去锁后停止后续预热表。
    var cache = mock(CatalogCache.class);
    var queries = mock(QueryCacheInterceptor.class);
    var sessions = (ObjectProvider<SqlSessionFactory>) mock(ObjectProvider.class);
    when(sessions.getObject()).thenReturn(mock(SqlSessionFactory.class));
    when(cache.reachable()).thenReturn(true);
    when(queries.warmupLockKey()).thenReturn("test:lock");
    when(cache.tryLock(eq("test:lock"), any())).thenReturn("holder");
    when(cache.renewLock(any(), any(), any())).thenReturn(false);
    when(queries.warmTable(eq("notices"), any(), any(), any())).thenAnswer(call -> { Thread.sleep(350); return 10; });
    var warmup = new CatalogWarmup(mock(RecordRepository.class), cache, queries, sessions, "notices,papers", 300);
    try {
      warmup.warm();
      verify(queries, never()).warmTable(eq("papers"), any(), any(), any());
      verify(cache).unlock("test:lock", "holder");
    } finally { warmup.shutdown(); }
  }
}
