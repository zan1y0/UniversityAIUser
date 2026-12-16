package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.service.search.impl.SearchIndexServiceImpl;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;

class GlobalSearchSyncTests {
  @Test void archiveChangesFeedBothPipelinesAndRestoreSearchFields() throws Exception {
    var db=new SearchDatabase();db.seed();
    db.jdbc.update("INSERT INTO program_catalog_archive(program_id,original_payload) VALUES ('major',?)","{\"department\":\"独有学院\",\"directions\":\"独有研究方向\",\"majorCode\":\"085404\"}");
    var major=db.source.document(db.source.current("programs","major"));
    assertTrue(major.content().contains("独有学院"));assertTrue(major.content().contains("独有研究方向"));
    assertEquals("085404",major.programCode());
    var original=ProgramSearchSource.current(db.jdbc,"major");
    assertEquals("独有学院",original.path("college").asText());
    assertEquals(2,db.jdbc.queryForObject("SELECT COUNT(*) FROM program_search_outbox",Integer.class));
    assertEquals(2,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE source_table='programs'",Integer.class));
  }
  @Test void actualTriggersCaptureCreateUpdateDeleteAndRollback() throws Exception {
    var db=new SearchDatabase();
    db.insert("notices","n","public","{\"title\":\"first\"}");
    db.jdbc.update("UPDATE notices SET payload=? WHERE id='n'","{\"title\":\"second\"}");
    db.jdbc.update("DELETE FROM notices WHERE id='n'");
    assertEquals(3,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
    var tx=new TransactionTemplate(new DataSourceTransactionManager(db.ds));
    tx.execute(status->{db.insert("subjects","rollback","public","{}");status.setRollbackOnly();return null;});
    assertEquals(3,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
  }
  @Test void onlyFailedEventStopsAndAdministrativeReplayRecovers() throws Exception {
    var db=new SearchDatabase();db.seed();
    var gateway=mock(GlobalSearchGateway.class);var client=mock(ElasticsearchHttpGateway.class);
    when(gateway.client()).thenReturn(client);when(gateway.aliasReady()).thenReturn(true);
    var props=new GlobalSearchProperties();props.setEnabled(true);props.setSyncEnabled(true);
    var service=new SearchIndexServiceImpl(db.jdbc,db.ds,new TransactionTemplate(new DataSourceTransactionManager(db.ds)),db.source,gateway,props);
    db.jdbc.update("UPDATE global_search_outbox SET attempts=9 WHERE source_table='notices'");
    var failing=new AtomicBoolean(true);
    when(client.bulk(anyString(),anyList(),anyList())).thenAnswer(call->{
      List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);
      if(failing.get() && docs.stream().anyMatch(d->d.id().startsWith("ARTICLE:"))) throw new RuntimeException("bad article");
      return 1;
    });
    service.relay();
    assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE status='FAILED'",Integer.class));
    assertEquals(4,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE status='DONE'",Integer.class));
    long id=db.jdbc.queryForObject("SELECT id FROM global_search_outbox WHERE status='FAILED'",Long.class);
    assertEquals(1,service.replay(id));failing.set(false);service.relay();
    assertEquals(5,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE status='DONE'",Integer.class));
  }
  @Test void snapshotRebuildCatchesConcurrentChangeAndVerifiesEveryDocumentBeforeSwap() throws Exception {
    var db=new SearchDatabase();db.seed();
    var gateway=mock(GlobalSearchGateway.class);var client=mock(ElasticsearchHttpGateway.class);
    when(gateway.client()).thenReturn(client);when(gateway.aliasReady()).thenReturn(true);
    var index=new HashMap<String,com.fasterxml.jackson.databind.JsonNode>();
    var changed=new AtomicBoolean(false);
    when(client.bulk(anyString(),anyList(),anyList())).thenAnswer(call->{
      List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);List<String> deletes=call.getArgument(2);
      docs.forEach(d->index.put(d.id(),d.document()));deletes.forEach(index::remove);
      if(changed.compareAndSet(false,true)) db.jdbc.update("UPDATE subjects SET payload=? WHERE id='course'","{\"name\":\"并发修改后的课程\"}");
      return docs.size()+deletes.size();
    });
    doAnswer(call->{List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);docs.forEach(d->assertEquals(d.document(),index.get(d.id())));return null;}).when(gateway).verify(anyString(),anyList());
    when(client.count(anyString())).thenAnswer(call->(long)index.size());
    var props=new GlobalSearchProperties();props.setEnabled(true);props.setSyncEnabled(true);
    var service=new SearchIndexServiceImpl(db.jdbc,db.ds,new TransactionTemplate(new DataSourceTransactionManager(db.ds)),db.source,gateway,props);
    var result=service.rebuild();
    assertEquals(6,result.path("documents").asInt());
    assertEquals("并发修改后的课程",index.get("COURSE:subjects:course").path("title").asText());
    verify(client).swapAlias(eq("university_global_search"),anyString());
    assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE status!='DONE'",Integer.class));
    verify(client,never()).deleteIndex(anyString());
  }
}
