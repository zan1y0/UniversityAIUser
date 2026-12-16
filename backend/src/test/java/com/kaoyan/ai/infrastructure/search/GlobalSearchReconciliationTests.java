package com.kaoyan.ai.infrastructure.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.service.search.impl.SearchIndexServiceImpl;
import com.kaoyan.ai.search.SearchDatabase;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class GlobalSearchReconciliationTests {
  @Test void contentComparisonDistinguishesMissingChangedAndMatchingDocuments() {
    var client=mock(ElasticsearchHttpGateway.class);
    var gateway=gateway(client);
    var document=new ProgramSearchGateway.ProgramDocument("ARTICLE:notices:n",Jsons.obj("title","真实内容"));
    when(client.request(eq("POST"),eq("/index/_mget"),any(),eq(10000),eq(false)))
        .thenReturn(Jsons.obj("docs",List.of(Jsons.obj("_id",document.id(),"found",true,"_source",document.document()))));
    assertTrue(gateway.differences("index",List.of(document)).isEmpty());
    when(client.request(eq("POST"),eq("/index/_mget"),any(),eq(10000),eq(false)))
        .thenReturn(Jsons.obj("docs",List.of(Jsons.obj("_id",document.id(),"found",false))));
    assertEquals(List.of(document),gateway.differences("index",List.of(document)));
    when(client.request(eq("POST"),eq("/index/_mget"),any(),eq(10000),eq(false)))
        .thenReturn(Jsons.obj("docs",List.of(Jsons.obj("_id",document.id(),"found",true,"_source",Jsons.obj("title","过时内容")))));
    assertEquals(List.of(document),gateway.differences("index",List.of(document)));
    assertThrows(SearchUnavailableException.class,()->gateway.verify("index",List.of(document)));
  }

  @Test void malformedMgetAndItemErrorsAreNeverTreatedAsMissingData() {
    var client=mock(ElasticsearchHttpGateway.class);var gateway=gateway(client);
    var docs=List.of(new ProgramSearchGateway.ProgramDocument("n",Jsons.obj("title","内容")));
    for(var response:List.of(Jsons.obj(),Jsons.obj("docs",List.of()),
        Jsons.obj("docs",List.of(Jsons.obj("_id","n","error",Jsons.obj("type","unavailable")))),
        Jsons.obj("docs",List.of(Jsons.obj("_id","wrong","found",false))),
        Jsons.obj("docs",List.of(Jsons.obj("_id","n","found",true))),
        Jsons.obj("docs",List.of(Jsons.obj("_id","n"))))) {
      when(client.request(eq("POST"),eq("/index/_mget"),any(),eq(10000),eq(false))).thenReturn(response);
      assertThrows(SearchUnavailableException.class,()->gateway.differences("index",docs));
    }
  }

  @Test void reconciliationOnlyQueuesActualDriftAndDoesNotDuplicatePendingEvents() throws Exception {
    var db=new SearchDatabase();db.seed();db.jdbc.update("DELETE FROM global_search_outbox");
    var gateway=mock(GlobalSearchGateway.class);var client=mock(ElasticsearchHttpGateway.class);
    when(gateway.client()).thenReturn(client);when(gateway.aliasReady()).thenReturn(true);
    when(gateway.openPit()).thenReturn("pit");
    var drift=new AtomicBoolean(false);var seen=new HashSet<String>();
    when(gateway.differences(anyString(),anyList())).thenAnswer(call->{
      List<ProgramSearchGateway.ProgramDocument> docs=call.getArgument(1);
      docs.forEach(doc->seen.add(doc.id()));
      return drift.get()?docs.stream().filter(doc->doc.id().equals("ARTICLE:notices:article")).toList():List.of();
    });
    when(gateway.scan(any())).thenAnswer(call->{
      var body=(com.fasterxml.jackson.databind.node.ObjectNode)call.getArgument(0);
      var hits=drift.get() && !body.has("search_after")?List.of(Jsons.obj("_id","ARTICLE:notices:removed",
          "_source",Jsons.obj("id","ARTICLE:notices:removed","sourceTable","notices","bizId","removed"),
          "sort",List.of("ARTICLE:notices:removed"))):List.of();
      return Jsons.obj("timed_out",false,"_shards",Jsons.obj("failed",0),"hits",Jsons.obj("total",Jsons.obj("value",hits.size(),"relation","eq"),"hits",hits));
    });
    var service=service(db,gateway);
    assertEquals(0,service.reconcile());assertEquals(6,seen.size());
    assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
    drift.set(true);
    assertEquals(2,service.reconcile());
    assertEquals(0,service.reconcile());
    assertEquals(Set.of("article","removed"),new HashSet<>(db.jdbc.queryForList("SELECT biz_id FROM global_search_outbox",String.class)));
    verify(gateway,times(3)).closePit("pit");
  }

  @Test void reconciliationPropagatesTransportFailuresAndSkipsUninitializedAliases() throws Exception {
    var db=new SearchDatabase();db.seed();db.jdbc.update("DELETE FROM global_search_outbox");
    var gateway=mock(GlobalSearchGateway.class);var service=service(db,gateway);
    when(gateway.aliasReady()).thenReturn(false);
    assertEquals(0,service.reconcile());verify(gateway,never()).openPit();
    when(gateway.aliasReady()).thenReturn(true);
    when(gateway.differences(anyString(),anyList())).thenThrow(new SearchUnavailableException("mget timeout"));
    assertThrows(SearchUnavailableException.class,service::reconcile);
    assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
  }

  private static GlobalSearchGateway gateway(ElasticsearchHttpGateway client) {
    var props=new GlobalSearchProperties();props.setEnabled(true);
    var beans=new StaticListableBeanFactory(Map.of("client",client));
    return new GlobalSearchGateway(beans.getBeanProvider(ElasticsearchHttpGateway.class),props);
  }
  private static SearchIndexServiceImpl service(SearchDatabase db,GlobalSearchGateway gateway) {
    var props=new GlobalSearchProperties();props.setEnabled(true);props.setSyncEnabled(true);
    return new SearchIndexServiceImpl(db.jdbc,db.ds,new TransactionTemplate(new DataSourceTransactionManager(db.ds)),db.source,gateway,props);
  }
}
