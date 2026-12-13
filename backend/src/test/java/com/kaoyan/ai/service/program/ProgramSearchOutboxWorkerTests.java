/**
 * 文件说明：用内存数据库验证 outbox 增量同步的幂等重建、删除事件和失败退避。
 */
package com.kaoyan.ai.service.program;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway.ProgramDocument;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class ProgramSearchOutboxWorkerTests {
  private JdbcTemplate jdbc;
  private ProgramSearchGateway gateway;
  private ObjectProvider<ProgramSearchGateway> gateways;
  private ProgramSearchOutboxWorker worker;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() { // 初始化当前测试用例的依赖和模拟数据。
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:h2:mem:outbox-" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "sa",
            "");
    jdbc = new JdbcTemplate(dataSource);
    jdbc.execute(
        "CREATE TABLE programs (id VARCHAR(64) PRIMARY KEY, owner_id VARCHAR(64) NOT NULL, payload LONGTEXT NOT NULL)");
    jdbc.execute(
        "CREATE TABLE program_search_outbox (id BIGINT AUTO_INCREMENT PRIMARY KEY, program_id VARCHAR(64) NOT NULL, "
            + "status VARCHAR(16) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0, "
            + "next_attempt_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP, last_error VARCHAR(500), "
            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP)");
    jdbc.execute(
        "CREATE TABLE program_search_sync_state (id INT PRIMARY KEY, maintenance INT NOT NULL DEFAULT 0)");
    jdbc.update("INSERT INTO program_search_sync_state (id, maintenance) VALUES (1, 0)");

    ElasticsearchProperties props = new ElasticsearchProperties();
    props.setEnabled(true);
    props.getSync().setEnabled(true);
    gateway = mock(ProgramSearchGateway.class);
    gateways = mock(ObjectProvider.class);
    when(gateways.getIfAvailable()).thenReturn(gateway);
    TransactionTemplate transactions =
        new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    worker = new ProgramSearchOutboxWorker(jdbc, props, gateways, transactions);
  }

  @Test
  void reReadsCurrentPublicPayloadAndDeletesNonPublicProgram() { // 验证同步读取当前公开数据并删除已非公开的专业文档。
    jdbc.update(
        "INSERT INTO programs (id, owner_id, payload) VALUES (?, 'public', ?)",
        "p1",
        "{\"id\":\"p1\",\"schoolName\":\"东南大学\",\"major\":\"计算机技术\",\"year\":2026}");
    jdbc.update("INSERT INTO program_search_outbox (program_id) VALUES ('p1')");
    jdbc.update("INSERT INTO program_search_outbox (program_id) VALUES ('p2')");

    worker.relay();

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<ProgramDocument>> upserts = ArgumentCaptor.forClass(List.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<String>> deletes = ArgumentCaptor.forClass(List.class);
    verify(gateway).bulk(eq("program-search"), upserts.capture(), deletes.capture());
    assertEquals(1, upserts.getValue().size());
    assertEquals("p1", upserts.getValue().get(0).id());
    assertEquals("东南大学", upserts.getValue().get(0).document().path("schoolName").asText());
    assertEquals(List.of("p2"), deletes.getValue());
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM program_search_outbox WHERE status = 'DONE'", Integer.class));
  }

  @Test
  void maintenanceModeLeavesEventsPending() { // 验证维护模式下同步事件保持待处理状态。
    jdbc.update("UPDATE program_search_sync_state SET maintenance = 1 WHERE id = 1");
    jdbc.update("INSERT INTO program_search_outbox (program_id) VALUES ('p1')");

    worker.relay();

    verifyNoInteractions(gateway);
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM program_search_outbox WHERE status = 'PENDING'", Integer.class));
  }

  @Test
  void failedBulkBacksOffAndRecordsError() { // 验证批量同步失败后退避重试并记录错误。
    jdbc.update("INSERT INTO program_search_outbox (program_id) VALUES ('p1')");
    doThrow(new RuntimeException("cluster down"))
        .when(gateway)
        .bulk(anyString(), anyList(), anyList());

    worker.relay();

    Map<String, Object> row =
        jdbc.queryForMap(
            "SELECT status, attempts, last_error, next_attempt_at FROM program_search_outbox WHERE id = 1");
    assertEquals("PENDING", row.get("status"));
    assertEquals(1, ((Number) row.get("attempts")).intValue());
    assertTrue(String.valueOf(row.get("last_error")).contains("cluster down"));
    assertNotNull(row.get("next_attempt_at"));
  }
}
