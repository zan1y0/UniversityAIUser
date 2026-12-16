/**
 * 文件说明：MyBatis 查询缓存键、结果反序列化、认证排除及事务失效规则的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.mybatis.interceptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kaoyan.ai.infrastructure.cache.BusinessDataChanged;
import com.kaoyan.ai.infrastructure.cache.CatalogCache;
import java.util.*;
import org.apache.ibatis.builder.StaticSqlSource;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.session.*;
import org.junit.jupiter.api.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.*;

/**
 * MyBatis 查询缓存键、结果反序列化、认证排除及事务失效规则的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code CatalogCache cache}；{@code Executor executor}；{@code ApplicationEventPublisher events}；{@code QueryCacheInterceptor interceptor}。</p>
 */
class QueryCacheInterceptorTests {
  CatalogCache cache = mock(CatalogCache.class);
  Executor executor = mock(Executor.class);
  ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  QueryCacheInterceptor interceptor = new QueryCacheInterceptor(cache, new ObjectMapper(), "test-db", events);

  /**
   * 清理测试事务或线程上下文，防止跨用例状态残留。
   */
  @AfterEach void cleanup() { // 清理测试事务或线程上下文，防止跨用例状态残留。
     TransactionSynchronizationManager.clear(); }

  /**
   * 构造测试 MyBatis MappedStatement，模拟指定 SQL 和结果映射。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param sql 待检查或执行的 SQL 文本
   * @param command 后台任务命令或需发送的命令文本
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  MappedStatement statement(String id, String sql, SqlCommandType command) { // 构造测试 MyBatis MappedStatement，模拟指定 SQL 和结果映射。
    var configuration = new Configuration();
    return new MappedStatement.Builder(configuration, id, new StaticSqlSource(configuration, sql), command)
        .resultMaps(List.of(new ResultMap.Builder(configuration, "row", String.class, List.of()).build())).build();
  }

  /**
   * 构造并执行测试查询调用，用于检查缓存拦截行为。
   *
   * @param statement MyBatis 语句及结果映射定义
   * @param owner 资源所属用户或 public 公开归属
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Throwable 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  Object query(MappedStatement statement, String owner) throws Throwable { // 构造并执行测试查询调用，用于检查缓存拦截行为。
    return interceptor.intercept(new Invocation(executor, Executor.class.getMethod("query", MappedStatement.class,
        Object.class, RowBounds.class, ResultHandler.class), new Object[]{statement, owner, RowBounds.DEFAULT, null}));
  }

  /**
   * 验证命中缓存时不访问数据库并按结果类型反序列化。
   *
   * @throws Throwable 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 命中缓存时不访问数据库并按结果类型反序列化() throws Throwable { // 验证命中缓存时不访问数据库并按结果类型反序列化。
    when(cache.queryRevision(anyString())).thenReturn(Optional.of("r1"));
    when(executor.createCacheKey(any(), any(), any(), any())).thenReturn(new CacheKey(new Object[]{"u1"}));
    when(cache.read(anyString())).thenReturn(Optional.of("[\"cached\"]"));
    assertEquals(List.of("cached"), query(statement("ProgramQueryMapper.search", "select payload from programs", SqlCommandType.SELECT), "u1"));
    verify(executor, never()).query(any(), any(), any(), any());
  }

  /**
   * 验证缓存未命中回填且不同用户参数产生不同键。
   *
   * @throws Throwable 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 缓存未命中回填且不同用户参数产生不同键() throws Throwable { // 验证缓存未命中回填且不同用户参数产生不同键。
    when(cache.queryRevision(anyString())).thenReturn(Optional.of("r1"));
    when(executor.createCacheKey(any(), any(), any(), any())).thenAnswer(a -> new CacheKey(new Object[]{a.getArgument(1)}));
    when(cache.read(anyString())).thenReturn(Optional.empty());
    when(executor.query(any(), any(), any(), any())).thenReturn(List.of("database"));
    var statement = statement("MessagingMapper.history", "select content from message_chat_records", SqlCommandType.SELECT);
    query(statement, "u1"); query(statement, "u2");
    var keys = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(cache, times(2)).write(keys.capture(), eq("[\"database\"]"));
    assertNotEquals(keys.getAllValues().get(0), keys.getAllValues().get(1));
  }

  /**
   * 验证鉴权凭证和行锁必须实时读取。
   */
  @Test void 鉴权凭证和行锁必须实时读取() { // 验证鉴权凭证和行锁必须实时读取。
    for (String mapper : List.of("IdentityMapper.byId", "RbacMapper.permissions", "AuthTokenMapper.find", "IdempotencyMapper.find"))
      assertFalse(QueryCacheInterceptor.cacheable(mapper, "select * from app_users"));
    assertFalse(QueryCacheInterceptor.cacheable("TeachingMapper.lockClass", "select * from teaching_classes for update"));
    assertFalse(QueryCacheInterceptor.cacheable("AggregateMapper.findPayload", "select payload from jobs"));
    assertTrue(QueryCacheInterceptor.cacheable("ProgramQueryMapper.search", "select payload from programs"));
  }

  /**
   * 验证提交后统一失效回滚不失效并且不缓存写事务读取。
   *
   * @throws Throwable 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 提交后统一失效回滚不失效并且不缓存写事务读取() throws Throwable { // 验证提交后统一失效回滚不失效并且不缓存写事务读取。
    TransactionSynchronizationManager.initSynchronization();
    TransactionSynchronizationManager.setActualTransactionActive(true);
    var update = statement("MessagingMapper.send", "insert into message_chat_records values (1)", SqlCommandType.INSERT);
    var method = Executor.class.getMethod("update", MappedStatement.class, Object.class);
    interceptor.intercept(new Invocation(executor, method, new Object[]{update, null}));
    interceptor.intercept(new Invocation(executor, method, new Object[]{update, null}));
    verifyNoInteractions(cache);
    assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
    query(statement("MessagingMapper.history", "select content from message_chat_records", SqlCommandType.SELECT), "u1");
    verifyNoInteractions(cache);
    TransactionSynchronizationManager.getSynchronizations().get(0).afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
    verifyNoInteractions(cache);
    TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
    verify(cache).invalidateQueries(anyString());
    verify(events).publishEvent(any(BusinessDataChanged.class));
  }
}
