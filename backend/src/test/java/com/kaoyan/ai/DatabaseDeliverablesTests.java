/**
 * 文件说明：数据库交付脚本与项目数据库结构约定的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.repository.event.EventOutboxRepository;
import com.kaoyan.ai.repository.idempotency.IdempotencyRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * 数据库交付脚本与项目数据库结构约定的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code org.springframework.jdbc.core.JdbcTemplate verificationJdbc}；{@code UserAccountRepository accounts}；{@code IdempotencyRepository idempotency}；{@code EventOutboxRepository outbox}；{@code RecordRepository records}。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:database_deliverables;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.local-student-password=LocalStudy2026!",
      "app.seed-local=true"
    })
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DatabaseDeliverablesTests {
  @Autowired org.springframework.jdbc.core.JdbcTemplate verificationJdbc;
  @Autowired UserAccountRepository accounts;
  @Autowired IdempotencyRepository idempotency;
  @Autowired EventOutboxRepository outbox;
  @Autowired RecordRepository records;
  static final String OWNER = LocalDataInitializer.USER;
  static final String OTHER = LocalDataInitializer.SECOND;

  /**
   * 验证账号查询使用绑定参数且登录名受唯一约束。
   */
  @Test
  @Transactional
  void usersUseBoundParametersAndUniqueLogin() { // 验证账号查询使用绑定参数且登录名受唯一约束。
    var account =
        new UserAccount(id(), "' OR 1=1 --", "参数绑定验证", "hashed-test-value");
    accounts.create(account);
    assertEquals(account.id(), accounts.findByLoginName(account.loginName()).orElseThrow().id());
    assertTrue(accounts.findByLoginName("not-a-user").isEmpty());
    assertFalse(account.toString().contains("hashed-test-value"));
    assertThrows(
        DataIntegrityViolationException.class,
        () ->
            accounts.create(
                new UserAccount(
                    id(), account.loginName(), "重复", "another-hash")));
  }

  /**
   * 验证幂等键按用户和操作隔离，不能跨用户复用响应。
   */
  @Test
  @Transactional
  void idempotencyKeyIsIsolatedByUserAndOperation() { // 验证幂等键按用户和操作隔离，不能跨用户复用响应。
    String key = id();
    String original = "{\"code\":\"OK\",\"traceId\":\"original\"}";
    idempotency.save(OWNER, "op015", key, "a".repeat(64), 201, original);
    assertEquals(original, idempotency.find(OWNER, "op015", key).orElseThrow().responseBody());
    assertTrue(idempotency.find(OTHER, "op015", key).isEmpty());
    assertTrue(idempotency.find(OWNER, "op016", key).isEmpty());
    idempotency.delete(OTHER, "op015", key);
    assertTrue(idempotency.find(OWNER, "op015", key).isPresent());
    idempotency.delete(OWNER, "op015", key);
    assertTrue(idempotency.find(OWNER, "op015", key).isEmpty());
  }

  /**
   * 验证outbox 使用生成序号，并按用户归属和游标读取。
   */
  @Test
  @Transactional
  void outboxUsesGeneratedIdAndOwnedCursor() { // 验证outbox 使用生成序号，并按用户归属和游标读取。
    long before = outbox.latest(OWNER);
    long event = outbox.reserve(OWNER, "job.failed");
    outbox.complete(event, OWNER, obj("marker", "数据库往返"));
    assertTrue(event > before);
    assertEquals("数据库往返", outbox.after(OWNER, before).get(0).payload().path("marker").asText());
    assertTrue(outbox.after(OTHER, event - 1).stream().noneMatch(e -> e.id() == event));
    assertThrows(IllegalStateException.class, () -> outbox.complete(event, OTHER, obj()));
  }

  /**
   * 验证聚合记录增删改查保留归属和版本约束。
   */
  @Test
  @Transactional
  void aggregateCrudPreservesOwnerAndVersion() { // 验证聚合记录增删改查保留归属和版本约束。
    String resource = id();
    var value = obj("id", resource, "version", 1, "content", "初始");
    records.create("plans", resource, OWNER, value);
    assertThrows(ApiException.class, () -> records.get("plans", resource, OTHER));
    value.put("version", 2);
    value.put("content", "更新");
    records.update("plans", resource, OWNER, value, 1);
    assertEquals("更新", records.get("plans", resource, OWNER).path("content").asText());
    assertThrows(ApiException.class, () -> records.update("plans", resource, OWNER, value, 1));
    assertThrows(
        IllegalArgumentException.class, () -> records.list("plans; DROP TABLE app_users", OWNER));
    records.delete("plans", resource, OWNER);
    assertTrue(records.find("plans", resource, OWNER).isEmpty());
  }

  /**
   * 验证数据库交付测试只导出测试库种子数据。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @AfterAll
  void exportOnlyTestDatabaseSeedForSqlDeliverable() throws Exception { // 验证数据库交付测试只导出测试库种子数据。
    var snapshot = obj();
    snapshot.set("app_users", arr());
    for (var user :
        verificationJdbc
            .queryForList(
                "SELECT id,login_name,display_name,password_hash FROM app_users ORDER BY id"))
      snapshot
          .withArray("app_users")
          .add(
              obj(
                  "id",
                  user.get("id"),
                  "login_name",
                  user.get("login_name"),
                  "display_name",
                  user.get("display_name"),
                  "password_hash",
                  user.get("password_hash")));
    for (String table : new TreeSet<>(RecordRepository.TABLES)) {
      var rows = arr();
      for (var row :
          verificationJdbc
              .queryForList("SELECT id,owner_id,version,payload FROM " + table + " ORDER BY id"))
        rows.add(
            obj(
                "id",
                row.get("id"),
                "owner_id",
                row.get("owner_id"),
                "version",
                row.get("version"),
                "payload",
                parse(row.get("payload").toString())));
      if (!rows.isEmpty()) snapshot.set(table, rows);
    }
    Files.createDirectories(Path.of("target/verification"));
    Files.writeString(
        Path.of("target/verification/database-test-seed.json"), snapshot.toPrettyString());
  }
}
