package com.kaoyan.ai.service.catalog;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.kaoyan.ai.service.catalog.impl.ProgramSearchRebuildServiceImpl;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.search.SearchDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import java.util.*;
import java.sql.*;

/** 实际 H2 快照与触发器，保留锁、误删、别名响应丢失和未知状态保护测试。 */
class ProgramSearchRebuildServiceTests {
  private SearchDatabase db;
  private ProgramSearchGateway gateway;
  private ProgramSearchRebuildServiceImpl service;
  private Map<String,com.fasterxml.jackson.databind.JsonNode> indexed;
  @BeforeEach void setUp() throws Exception {
    db=new SearchDatabase();db.seed();gateway=mock(ProgramSearchGateway.class);indexed=new HashMap<>();
    when(gateway.clusterReady()).thenReturn(true);
    when(gateway.bulk(anyString(),anyList(),anyList())).thenAnswer(call->{
      List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);List<String> deletes=call.getArgument(2);
      docs.forEach(d->indexed.put(d.id(),d.document()));deletes.forEach(indexed::remove);return docs.size()+deletes.size();
    });
    doAnswer(call->{List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);docs.forEach(d->assertEquals(d.document(),indexed.get(d.id())));return null;}).when(gateway).verifyDocuments(anyString(),anyList());
    when(gateway.count(anyString())).thenAnswer(call->(long)indexed.size());
    var props=new ElasticsearchProperties();props.setEnabled(true);
    var beans=new StaticListableBeanFactory(Map.of("gateway",gateway));
    service=new ProgramSearchRebuildServiceImpl(db.jdbc,db.ds,props,beans.getBeanProvider(ProgramSearchGateway.class));
  }
  @Test void createFailureDoesNotDeleteAnIndexItDidNotCreate() {
    doThrow(new IllegalStateException("exists")).when(gateway).createIndex(anyString());
    assertThrows(IllegalStateException.class,()->service.rebuild());verify(gateway,never()).deleteIndex(anyString());
  }
  @Test void lockAndReleaseUseTheSameJdbcConnection() throws Exception {
    Connection connection=mock(Connection.class);DatabaseMetaData metadata=mock(DatabaseMetaData.class);
    when(connection.getMetaData()).thenReturn(metadata);when(metadata.getDatabaseProductName()).thenReturn("MySQL");
    PreparedStatement statement=mock(PreparedStatement.class);ResultSet rows=mock(ResultSet.class);
    when(connection.prepareStatement(anyString())).thenReturn(statement);when(statement.executeQuery()).thenReturn(rows);
    when(rows.next()).thenReturn(true);when(rows.getLong(1)).thenReturn(1L);
    assertTrue((Boolean)org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"acquireLock",connection));
    org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"releaseLock",connection);
    verify(connection).prepareStatement("SELECT GET_LOCK(?, 0)");verify(connection).prepareStatement("SELECT RELEASE_LOCK(?)");
  }
  @Test void aliasCommittedButResponseLostIsTreatedAsSuccess() {
    doThrow(new IllegalStateException("timeout")).when(gateway).swapAlias(anyString(),anyString());
    when(gateway.aliasPointsTo(anyString(),anyString())).thenReturn(true);
    assertEquals(1,service.rebuild().total());verify(gateway,never()).deleteIndex(anyString());
  }
  @Test void failedSwapDeletesNewIndexOnlyWhenAliasConfirmedNotPointing() {
    doThrow(new IllegalStateException("rejected")).when(gateway).swapAlias(anyString(),anyString());
    when(gateway.aliasPointsTo(anyString(),anyString())).thenReturn(false);
    assertThrows(IllegalStateException.class,()->service.rebuild());verify(gateway).deleteIndex(anyString());
  }
  @Test void unknownAliasStateKeepsNewIndexForManualRecovery() {
    doThrow(new IllegalStateException("timeout")).when(gateway).swapAlias(anyString(),anyString());
    when(gateway.aliasPointsTo(anyString(),anyString())).thenThrow(new IllegalStateException("unknown"));
    assertThrows(IllegalStateException.class,()->service.rebuild());verify(gateway,never()).deleteIndex(anyString());
  }
  @Test void concurrentUpdateIsCaughtUpBeforeTheVerifiedSwap() {
    var once=new java.util.concurrent.atomic.AtomicBoolean();
    doAnswer(call->{
      List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);docs.forEach(d->indexed.put(d.id(),d.document()));
      if(once.compareAndSet(false,true)) db.jdbc.update("UPDATE programs SET payload=? WHERE id='major'","{\"id\":\"major\",\"schoolName\":\"北京大学\",\"major\":\"修改后的专业\",\"year\":2026}");
      return docs.size();
    }).when(gateway).bulk(anyString(),anyList(),anyList());
    service.rebuild();assertEquals("修改后的专业",indexed.get("major").path("major").asText());
  }
  @Test void failedContentVerificationNeverSwitchesAlias() {
    doThrow(new SearchUnavailableException("content mismatch")).when(gateway).verifyDocuments(anyString(),anyList());
    assertThrows(SearchUnavailableException.class,()->service.rebuild());verify(gateway,never()).swapAlias(anyString(),anyString());
  }
}
