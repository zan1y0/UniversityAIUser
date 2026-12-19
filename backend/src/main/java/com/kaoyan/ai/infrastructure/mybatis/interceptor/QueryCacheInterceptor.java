/**
 * 文件说明：MyBatis 查询缓存拦截器，按 SQL 和参数缓存结果，在业务写事务提交后切换版本，排除认证及锁查询。
 */
package com.kaoyan.ai.infrastructure.mybatis.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kaoyan.ai.infrastructure.cache.BusinessDataChanged;
import com.kaoyan.ai.infrastructure.cache.CatalogCache;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 所有 Mapper 共享的业务查询缓存。认证、锁、幂等、任务调度读取必须保持数据库实时语义。
 * MyBatis 查询缓存拦截器，按 SQL 和参数缓存结果，在业务写事务提交后切换版本，排除认证及锁查询。
 * <p>主要协作依赖：{@code CatalogCache cache}；{@code ObjectMapper json}；{@code org.springframework.context.ApplicationEventPublisher events}。</p>
 */

//拦住 Mapper，先查缓存。判断查询能否缓存，根据数据源、缓存版本、SQL 和参数生成 Redis Key，然后调用 cache.read(key)
@Component
@Intercepts({
  @Signature(type = Executor.class, method = "query", args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
  @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
})
public class QueryCacheInterceptor implements Interceptor {
  private static final ThreadLocal<Boolean> BYPASS = ThreadLocal.withInitial(() -> false);
  private final CatalogCache cache;
  private final ObjectMapper json;
  private final String namespace;
  private final org.springframework.context.ApplicationEventPublisher events;

  /**
   * 创建QueryCacheInterceptor实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param cache Redis 查询缓存组件
   * @param json JSON 序列化器或已序列化正文
   * @param database 数据源连接标识，用于隔离缓存命名空间
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public QueryCacheInterceptor(CatalogCache cache, ObjectMapper json,
      @Value("${spring.datasource.url:default}") String database, org.springframework.context.ApplicationEventPublisher events) { // 初始化QueryCacheInterceptor，保存依赖或初始数据。
    this.cache = cache;
    this.events = events;
    this.json = json;
    this.namespace = "kaoyan:query:v2:" + digest(database) + ":";
  }

  /**
   * 拦截 Mapper 查询和写入：合适的读请求先查 Redis，未命中回填；业务写入提交后统一切换版本，回滚不失效。
   *
   * @param invocation MyBatis 被拦截调用，包含目标执行器、方法和参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Throwable 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Override
  public Object intercept(Invocation invocation) throws Throwable { // 拦截 Mapper 查询和写入：合适的读请求先查 Redis，未命中回填。
    var args = invocation.getArgs();
    var statement = (MappedStatement) args[0];
    if (invocation.getMethod().getName().equals("update")) {
      Object result = invocation.proceed();
      // 会话续活每个请求都会写，调度和 outbox 也只维护运行状态；它们不应冲掉全部业务缓存。
      String mutationSql = statement.getBoundSql(args[1]).getSql().toLowerCase(Locale.ROOT);
      if (statement.getId().matches(".*(AuthTokenMapper|EmailChallengeMapper|IdempotencyMapper|EventOutboxMapper)\\..*")
          || mutationSql.matches("(?s).*\\b(insert\\s+into|update|delete\\s+from)\\s+(jobs|job_commands)\\b.*")) return result;
      // 失效在提交之后；回滚不发布任何未提交数据。一次事务只需登记一次。
      if (TransactionSynchronizationManager.isSynchronizationActive()) {
        if (!dirty()) TransactionSynchronizationManager.registerSynchronization(new Invalidation());
      } else changed();
      return result;
    }
    if (BYPASS.get() || !readContext()) return invocation.proceed();
    String sql = statement.getBoundSql(args[1]).getSql().toLowerCase(Locale.ROOT);
    boolean eligible = !statement.getResultMaps().isEmpty()
        && statement.getResultMaps().stream().noneMatch(m -> m.getType().getSimpleName().matches("UserAccount|EmailAccount|TokenSession"))
        && args[3] == null && cacheable(statement.getId(), sql);
    if (!eligible && !TransactionSynchronizationManager.isActualTransactionActive()) return invocation.proceed();
    // 在事务第一次查询前固定版本，避免后续查询把旧数据库快照写进新缓存版本。
    var revision = revisionForRead();
    if (!eligible || revision.isEmpty()) return invocation.proceed();
    var executor = (Executor) invocation.getTarget();
    String key = namespace + revision.get() + ":" + digest(executor.createCacheKey(statement,
        args[1], (RowBounds) args[2], statement.getBoundSql(args[1])).toString());
    var type = json.getTypeFactory().constructCollectionType(List.class, statement.getResultMaps().get(0).getType());


    var cached = cache.read(key);
    // ① Redis 有数据：还原结果，直接返回
    if (cached.isPresent()) {
      try { return json.readValue(cached.get(), type); }
      catch (Exception malformed) { /* 旧格式、损坏缓存按未命中处理。 */ }
    }
    // ② Redis 没数据：继续执行原来的 MyBatis 查询
    Object result = invocation.proceed();
    try { cache.write(key, json.writeValueAsString(result)); }
    catch (Exception serialization) { /* 缓存失败不能改变业务查询结果。 */ }
    return result;
  }

  /**
   * 返回当前数据库查询命名空间下的预热锁键，隔离不同数据源的预热任务。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String warmupLockKey() { // 返回当前数据库查询命名空间下的预热锁键，隔离不同数据源的预热任务。
     return namespace + "warmup:lock"; }

  /**
   * 预热直接回源，再按真正的 Mapper 查询键批量填充，避免逐条查询。
   * 绕过查询缓存批量读取公开表，为真实 Mapper 列表和单条查询生成一致的缓存键，并在确认持锁后批量写入。
   *
   * @param table 白名单业务表名
   * @param loader 直接从数据库加载预热数据的回调
   * @param configuration MyBatis 映射配置
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public int warmTable(String table, java.util.function.Supplier<java.util.List<com.fasterxml.jackson.databind.node.ObjectNode>> loader,
      org.apache.ibatis.session.Configuration configuration) throws Exception { // 预热直接回源，再按真正的 Mapper 查询键批量填充，避免逐条查询。
    return warmTable(table, loader, configuration, () -> true);
  }

  /**
   * 绕过查询缓存批量读取公开表，为真实 Mapper 列表和单条查询生成一致的缓存键，并在确认持锁后批量写入。
   *
   * @param table 白名单业务表名
   * @param loader 直接从数据库加载预热数据的回调
   * @param configuration MyBatis 映射配置
   * @param owned 判断当前预热锁是否仍由本实例持有的回调
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public int warmTable(String table, java.util.function.Supplier<java.util.List<com.fasterxml.jackson.databind.node.ObjectNode>> loader,
      org.apache.ibatis.session.Configuration configuration, java.util.function.BooleanSupplier owned) throws Exception { // 绕过查询缓存批量读取公开表，为真实 Mapper 列表和单条查询生成一致的缓存键，并在确认持锁后批量写入。
    var revision = cache.queryRevision(namespace);
    if (revision.isEmpty()) throw new IllegalStateException("Redis 暂不可用");
    java.util.List<com.fasterxml.jackson.databind.node.ObjectNode> rows;
    BYPASS.set(true);
    try { rows = loader.get(); } finally { BYPASS.remove(); }
    var entries = new java.util.LinkedHashMap<String, String>();
    Executor executor = configuration.newExecutor(null);
    try {
      var list = configuration.getMappedStatement("com.kaoyan.ai.mapper.record.AggregateMapper.findByOwner");
      var listParams = java.util.Map.of("table", new com.kaoyan.ai.model.record.query.AggregateTable(table), "owner", "public");
      entries.put(warmKey(executor, list, listParams, revision.get()), json.writeValueAsString(rows.stream().map(Object::toString).toList()));
      var item = configuration.getMappedStatement("com.kaoyan.ai.mapper.record.AggregateMapper.findPayload");
      for (var row : rows) {
        var params = java.util.Map.of("table", new com.kaoyan.ai.model.record.query.AggregateTable(table), "owner", "public", "id", row.path("id").asText());
        entries.put(warmKey(executor, item, params, revision.get()), json.writeValueAsString(java.util.List.of(row.toString())));
      }
      if (!owned.getAsBoolean()) throw new IllegalStateException("预热锁已失效");
      cache.putAll(entries);
      if (!cache.reachable()) throw new IllegalStateException("预热写入失败，将自动重试");
      return entries.size();
    } finally { executor.close(false); }
  }

  /**
   * 按 Mapper、绑定 SQL、参数和查询版本计算预热键，使预热结果可被普通查询命中。
   *
   * @param executor 查询、后台任务或邮件执行器
   * @param statement MyBatis 语句及结果映射定义
   * @param parameters 绑定到 MyBatis 查询的参数对象
   * @param revision 当前查询缓存版本
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String warmKey(Executor executor, MappedStatement statement, Object parameters, String revision) { // 按 Mapper、绑定 SQL、参数和查询版本计算预热键，使预热结果可被普通查询命中。
    return namespace + revision + ":" + digest(executor.createCacheKey(statement, parameters, RowBounds.DEFAULT,
        statement.getBoundSql(parameters)).toString());
  }

  /**
   * 取得本次读使用的缓存版本，并在事务首次查询后固定版本，避免旧数据库快照污染新版本缓存。
   *
   * @return 处理得到的 {@code java.util.Optional<String>} 对象，供调用链后续步骤使用
   */
  private java.util.Optional<String> revisionForRead() { // 取得本次读使用的缓存版本，并在事务首次查询后固定版本，避免旧数据库快照污染新版本缓存。
    if (!TransactionSynchronizationManager.isSynchronizationActive()) return cache.queryRevision(namespace);
    for (var synchronization : TransactionSynchronizationManager.getSynchronizations())
      if (synchronization instanceof ReadVersion read) return read.revision;
    var revision = cache.queryRevision(namespace);
    TransactionSynchronizationManager.registerSynchronization(new ReadVersion(revision));
    return revision;
  }

  /**
   * 当前事务固定的查询缓存版本，防止同一数据库快照跨版本回填。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param revision 当前查询缓存版本
   */
  private record ReadVersion(java.util.Optional<String> revision) implements TransactionSynchronization {}

  /**
   * 事务提交后的缓存失效回调，事务回滚时不触发版本切换。
   */
  private final class Invalidation implements TransactionSynchronization {
    /**
     * 数据库事务成功提交后执行通知或缓存失效动作，回滚时不触发。
     */
    @Override public void afterCommit() { // 数据库事务成功提交后执行通知或缓存失效动作，回滚时不触发。
       changed(); }
  }

  /**
   * 判断当前事务是否已登记业务写入失效回调，用于避免重复登记和读取旧缓存。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean dirty() { // 判断当前事务是否已登记业务写入失效回调，用于避免重复登记和读取旧缓存。
    return TransactionSynchronizationManager.isSynchronizationActive()
        && TransactionSynchronizationManager.getSynchronizations().stream().anyMatch(Invalidation.class::isInstance);
  }

  /**
   * 切换 Redis 查询版本并发布业务数据变更事件，触发消息订阅刷新。
   */
  private void changed() { // 切换 Redis 查询版本并发布业务数据变更事件，触发消息订阅刷新。
    cache.invalidateQueries(namespace);
    events.publishEvent(new BusinessDataChanged());
  }

  /**
   * 排除身份认证、权限、幂等、任务调度和行锁等必须实时查询的 SQL 与 Mapper。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param sql 待检查或执行的 SQL 文本
   * @return 语句不涉及被排除的认证、权限、锁和调度数据时为 true
   */
  static boolean cacheable(String id, String sql) { // 排除身份认证、权限、幂等、任务调度和行锁等必须实时查询的 SQL 与 Mapper。
    return !id.matches(".*(Auth|Identity|Rbac|UserAccount|Permission|Role|Idempotency|EventOutbox|Email|Verification).*" )
        && !sql.matches("(?s).*\\b(for\\s+update|for\\s+share|jobs|job_commands|event_outbox|idempotency_keys|password_hash|refresh_tokens|email_verification_codes)\\b.*");
  }

  /**
   * 根据事务是否只读、是否已有写入及 HTTP 请求场景决定能否参与读缓存。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean readContext() { // 根据事务是否只读、是否已有写入及 HTTP 请求场景决定能否参与读缓存。
    if (!TransactionSynchronizationManager.isActualTransactionActive()) return true;
    if (dirty()) return false;
    if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) return true;
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
        && (request.getRequest().getMethod().equals("GET")
            || java.util.Set.of("/api/v1/schools/recommendations", "/api/v1/schools/comparisons")
                .contains(request.getRequest().getRequestURI()));
  }

  /**
   * 计算 SHA-256 十六进制摘要，压缩数据源和 MyBatis 查询缓存键的字符串表示。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  static String digest(String value) { // 计算 SHA-256 十六进制摘要，压缩数据源和 MyBatis 查询缓存键的字符串表示。
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
    catch (Exception e) { throw new IllegalStateException(e); }
  }
}
