/**
 * 文件说明：验证重建锁使用同一数据库会话、创建失败不误删索引，以及别名切换结果确认。
 */
package com.kaoyan.ai.service.program;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

class ProgramSearchRebuildServiceTests {
  private JdbcTemplate jdbc;
  private DataSource dataSource;
  private Connection connection;
  private ProgramSearchGateway gateway;
  private ElasticsearchProperties props;
  private ProgramSearchRebuildService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() throws Exception { // 初始化当前测试用例的依赖和模拟数据。
    jdbc = mock(JdbcTemplate.class);
    dataSource = mock(DataSource.class);
    connection = mock(Connection.class);
    gateway = mock(ProgramSearchGateway.class);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.prepareStatement(anyString()))
        .thenAnswer(
            invocation -> {
              PreparedStatement statement = mock(PreparedStatement.class);
              ResultSet resultSet = mock(ResultSet.class);
              when(statement.executeQuery()).thenReturn(resultSet);
              when(resultSet.next()).thenReturn(true);
              when(resultSet.getLong(1)).thenReturn(1L);
              return statement;
            });
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    when(gateway.clusterReady()).thenReturn(true);

    props = new ElasticsearchProperties();
    props.setEnabled(true);
    props.setIndexAlias("program-search");
    props.setIndexPrefix("program-search-v");
    ObjectProvider<ProgramSearchGateway> gateways = mock(ObjectProvider.class);
    when(gateways.getIfAvailable()).thenReturn(gateway);
    service = new ProgramSearchRebuildService(jdbc, dataSource, props, gateways);
  }

  @Test
  void createFailureDoesNotDeleteAnIndexItDidNotCreate() { // 验证创建索引失败后不会删除非本次创建的索引。
    doThrow(new IllegalStateException("index already exists"))
        .when(gateway)
        .createIndex(anyString());

    assertThrows(IllegalStateException.class, () -> service.rebuild());

    verify(gateway, never()).deleteIndex(anyString());
    verify(gateway, never()).aliasPointsTo(anyString(), anyString());
  }

  @Test
  void lockAndReleaseUseTheSameJdbcConnection() throws Exception { // 验证加锁和释放锁使用同一 JDBC 连接。
    doThrow(new IllegalStateException("stop after lock"))
        .when(gateway)
        .createIndex(anyString());

    assertThrows(IllegalStateException.class, () -> service.rebuild());

    verify(connection).prepareStatement("SELECT GET_LOCK(?, 0)");
    verify(connection).prepareStatement("SELECT RELEASE_LOCK(?)");
    verify(connection).close();
  }

  @Test
  void aliasCommittedButResponseLostIsTreatedAsSuccess() { // 验证别名已切换但响应丢失时仍按成功处理。
    when(jdbc.queryForObject(anyString(), eq(Long.class), any())).thenReturn(1L);
    when(gateway.count(anyString())).thenReturn(1L);
    doThrow(new IllegalStateException("read timed out"))
        .when(gateway)
        .swapAlias(anyString(), anyString());
    when(gateway.aliasPointsTo(eq("program-search"), anyString())).thenReturn(true);

    ProgramSearchRebuildService.RebuildResult result = service.rebuild();

    assertNotNull(result.index());
    verify(gateway, never()).deleteIndex(anyString());
  }

  @Test
  void failedSwapDeletesNewIndexOnlyWhenAliasConfirmedNotPointing() { // 验证切换失败时仅在确认别名未指向新索引后删除它。
    when(jdbc.queryForObject(anyString(), eq(Long.class), any())).thenReturn(1L);
    when(gateway.count(anyString())).thenReturn(1L);
    doThrow(new IllegalStateException("rejected"))
        .when(gateway)
        .swapAlias(anyString(), anyString());
    when(gateway.aliasPointsTo(eq("program-search"), anyString())).thenReturn(false);

    assertThrows(IllegalStateException.class, () -> service.rebuild());

    verify(gateway).deleteIndex(anyString());
  }

  @Test
  void unknownAliasStateKeepsNewIndexForManualRecovery() { // 验证别名状态未知时保留新索引供恢复。
    when(jdbc.queryForObject(anyString(), eq(Long.class), any())).thenReturn(1L);
    when(gateway.count(anyString())).thenReturn(1L);
    doThrow(new IllegalStateException("rejected"))
        .when(gateway)
        .swapAlias(anyString(), anyString());
    when(gateway.aliasPointsTo(eq("program-search"), anyString()))
        .thenThrow(new IllegalStateException("alias query failed"));

    assertThrows(IllegalStateException.class, () -> service.rebuild());

    verify(gateway, never()).deleteIndex(anyString());
  }

  @Test
  void refusesSecondRebuildWhenLockIsHeldByAnotherSession() throws Exception { // 验证其他会话持锁时拒绝再次重建。
    when(connection.prepareStatement(anyString()))
        .thenAnswer(
            invocation -> {
              PreparedStatement statement = mock(PreparedStatement.class);
              ResultSet resultSet = mock(ResultSet.class);
              when(statement.executeQuery()).thenReturn(resultSet);
              when(resultSet.next()).thenReturn(true);
              when(resultSet.getLong(1)).thenReturn(0L);
              return statement;
            });

    IllegalStateException error =
        assertThrows(IllegalStateException.class, () -> service.rebuild());

    assertTrue(error.getMessage().contains("已有重建任务"), error.getMessage());
    verify(gateway, never()).createIndex(anyString());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }
}
