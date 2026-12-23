/**
 * 文件说明：真实 Redis 查询命中、用户隔离、提交失效和回滚隔离的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.cache;

import static com.kaoyan.ai.common.util.Jsons.obj;
import static org.junit.jupiter.api.Assertions.*;

import com.kaoyan.ai.infrastructure.mybatis.interceptor.QueryCacheInterceptor;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.ProgramSearchService;
import java.util.UUID;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 真实 Redis 查询命中、用户隔离、提交失效和回滚隔离的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code RecordRepository records}；{@code RedisCache redis}；{@code JdbcTemplate jdbc}；{@code PlatformTransactionManager transactions}；{@code QueryCacheInterceptor queries}；{@code SqlSessionFactory sessions}。</p>
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:querycache;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.seed-local=false", "app.cache.redis-enabled=true", "app.cache.warmup-tables=", "app.mq.enabled=false"
})
class QueryCacheIntegrationTests {
  @Autowired RecordRepository records;
  @Autowired ProgramSearchService programSearch;
  @Autowired RedisCache redis;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager transactions;
  @Autowired QueryCacheInterceptor queries;
  @Autowired SqlSessionFactory sessions;

  /**
   * 检查真实 Redis 是否可用，不具备外部条件时跳过相关集成用例。
   */
  @BeforeEach void requireRedis() { // 检查真实 Redis 是否可用，不具备外部条件时跳过相关集成用例。
    boolean available;
    try { available = "PONG".equals(redis.ping()); } catch (Exception e) { available = false; }
    Assumptions.assumeTrue(available, "需要真实 Redis");
  }

  /**
   * 验证真实缓存命中用户隔离和提交失效。
   */
  @Test void 真实缓存命中用户隔离和提交失效() { // 验证真实缓存命中用户隔离和提交失效。
    String id = UUID.randomUUID().toString();
    records.create("profiles", id, "alice", obj("id", id, "version", 1, "name", "Alice"));
    String bobId = UUID.randomUUID().toString();
    records.create("profiles", bobId, "bob", obj("id", bobId, "version", 1, "name", "Bob"));
    assertEquals("Alice", records.get("profiles", id, "alice").path("name").asText());
    assertEquals("Bob", records.get("profiles", bobId, "bob").path("name").asText());
    assertThrows(com.kaoyan.ai.common.exception.ApiException.class, () -> records.get("profiles", id, "bob"));
    jdbc.update("UPDATE profiles SET payload=? WHERE id=? AND owner_id='alice'",
        obj("id", id, "version", 1, "name", "DatabaseOnly").toString(), id);
    assertEquals("Alice", records.get("profiles", id, "alice").path("name").asText(), "命中缓存，没有重新查库");
    new TransactionTemplate(transactions).executeWithoutResult(status ->
        records.update("profiles", id, "alice", obj("id", id, "version", 2, "name", "Committed"), 1));
    assertEquals("Committed", records.get("profiles", id, "alice").path("name").asText());
    assertEquals("Bob", records.get("profiles", bobId, "bob").path("name").asText());
  }

  /**
   * 验证写事务读到自身修改但回滚不污染缓存。
   */
  @Test void 写事务读到自身修改但回滚不污染缓存() { // 验证写事务读到自身修改但回滚不污染缓存。
    String id = UUID.randomUUID().toString();
    records.create("profiles", id, "owner", obj("id", id, "version", 1, "name", "Before"));
    assertEquals("Before", records.get("profiles", id, "owner").path("name").asText());
    new TransactionTemplate(transactions).executeWithoutResult(status -> {
      records.update("profiles", id, "owner", obj("id", id, "version", 2, "name", "Uncommitted"), 1);
      assertEquals("Uncommitted", records.get("profiles", id, "owner").path("name").asText());
      status.setRollbackOnly();
    });
    assertEquals("Before", records.get("profiles", id, "owner").path("name").asText());
  }

  /**
   * 验证预热键与实际查询键一致。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 预热键与实际查询键一致() throws Exception { // 验证预热键与实际查询键一致。
    String id = UUID.randomUUID().toString();
    records.create("notices", id, "public", obj("id", id, "version", 1, "title", "Warm"));
    assertTrue(queries.warmTable("notices", () -> records.list("notices", "public"), sessions.getConfiguration()) >= 2);
    jdbc.update("UPDATE notices SET payload=? WHERE id=?", obj("id", id, "version", 1, "title", "ChangedInDb").toString(), id);
    assertEquals("Warm", records.publicGet("notices", id).path("title").asText());
    assertTrue(records.list("notices", "public").stream().anyMatch(row -> row.path("title").asText().equals("Warm")));
  }
  @Test void programSearchUsesRedisAndRefreshesAfterCommit() {
    String id = UUID.randomUUID().toString();
    var program = obj("id", id, "year", 2098, "major", id, "schoolName", "Before");
    records.create("programs", id, "public", program);
    var query = obj("year", 2098, "major", id);
    assertEquals("Before", programSearch.search(query).path("items").get(0).path("schoolName").asText());
    program.put("schoolName", "DatabaseOnly");
    jdbc.update("UPDATE programs SET payload=? WHERE id=?", program.toString(), id);
    assertEquals("Before", programSearch.search(query).path("items").get(0).path("schoolName").asText());
    program.put("schoolName", "Committed");
    new TransactionTemplate(transactions).executeWithoutResult(status ->
        records.update("programs", id, "public", program, 1));
    assertEquals("Committed", programSearch.search(query).path("items").get(0).path("schoolName").asText());
  }
}
