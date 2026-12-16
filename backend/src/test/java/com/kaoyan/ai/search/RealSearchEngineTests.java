package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.model.search.query.GlobalSearchRequest;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.search.impl.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** 只允许本任务的隔离 19200 端口；所有索引带随机 it 后缀，不删除任何索引。 */
@EnabledIfEnvironmentVariable(named="SEARCH_REAL_ES_URL",matches="http://127\\.0\\.0\\.1:19200")
class RealSearchEngineTests {
  @Test void synchronizationBeforeInitialRebuildNeverAutoCreatesAnAliasNamedIndex() throws Exception {
    var fixture=new Fixture();fixture.indexes.relay();
    assertFalse(fixture.client.indexExists(fixture.props.getIndexAlias()));
    assertTrue(fixture.indexes.rebuild().path("documents").asLong()>0);
    assertTrue(fixture.client.indexExists(fixture.props.getIndexAlias()));
  }
  @Test void actualCjkSearchFiveTypesHighlightCodeRankingAndDatabaseSync() throws Exception {
    var fixture=new Fixture();var db=fixture.db;var client=fixture.client;var gateway=fixture.gateway;
    var built=fixture.indexes.rebuild();assertEquals(6,built.path("documents").asInt());
    var search=new GlobalSearchServiceImpl(gateway,new SearchCursorCodec(""),db.source,mock(CatalogService.class));
    var samples=Map.of(SearchBizType.QUESTION,"人工智能",SearchBizType.COURSE,"人工智能",SearchBizType.ARTICLE,"人工智能",SearchBizType.SCHOOL,"北大",SearchBizType.MAJOR,"085404");
    for(var sample:samples.entrySet()) {
      var page=search.search("student",new GlobalSearchRequest(sample.getValue(),List.of(sample.getKey()),20,null));
      assertFalse(page.items().isEmpty(),sample.toString());
      assertTrue(page.items().stream().allMatch(item->item.bizType()==sample.getKey()));
      if(sample.getKey()==SearchBizType.MAJOR) assertEquals(GlobalSearchConverter.schoolId("北京大学"),page.items().get(0).parentId());
    }
    assertFalse(search.search("student",new GlobalSearchRequest("计科",List.of(SearchBizType.MAJOR),20,null)).items().isEmpty());
    assertFalse(search.search("student",new GlobalSearchRequest("AI",List.of(SearchBizType.COURSE),20,null)).items().isEmpty());
    var highlighted=search.search("student",new GlobalSearchRequest("人工智能",List.of(SearchBizType.COURSE),20,null));
    assertTrue(highlighted.items().get(0).highlight().toString().contains("<mark>"));
    db.insert("notices","noisy","public","{\"title\":\"相关学习文章\",\"content\":\"人工智能课程 人工智能课程 人工智能课程\"}");
    fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
    var ranked=search.search("student",new GlobalSearchRequest("人工智能课程",List.of(),20,null));
    assertEquals(SearchBizType.COURSE,ranked.items().get(0).bizType());
    db.insert("notices","new","public","{\"title\":\"新增资料独特词\",\"content\":\"事务触发器验证\"}");
    fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
    assertEquals(1,search.search("student",new GlobalSearchRequest("新增资料独特词",List.of(SearchBizType.ARTICLE),20,null)).total());
    db.jdbc.update("UPDATE notices SET payload=? WHERE id='new'","{\"title\":\"修改资料独特词\",\"content\":\"事务更新验证\"}");
    fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
    assertEquals(1,search.search("student",new GlobalSearchRequest("修改资料独特词",List.of(SearchBizType.ARTICLE),20,null)).total());
    db.jdbc.update("DELETE FROM notices WHERE id='new'");fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
    assertEquals(0,search.search("student",new GlobalSearchRequest("修改资料独特词",List.of(SearchBizType.ARTICLE),20,null)).total());
    // 对每个真实来源分别执行新增、修改、删除；programs 同时验证 SCHOOL 和 MAJOR 两种投影。
    for(String table:new String[]{"questions","subjects","knowledge_trees","notices","programs"}) {
      String id="crud-"+table;
      var before=crudPayload(table,"统一同步验证初始");
      db.insert(table,id,"public",before.toString());fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
      var types=table.equals("programs")?List.of(SearchBizType.SCHOOL,SearchBizType.MAJOR):List.of(switch(table){case "questions"->SearchBizType.QUESTION;case "notices"->SearchBizType.ARTICLE;default->SearchBizType.COURSE;});
      for(var type:types) assertEquals(1,search.search("student",new GlobalSearchRequest("统一同步验证初始",List.of(type),20,null)).total(),table+" 新增");
      db.jdbc.update("UPDATE "+table+" SET payload=? WHERE id=?",crudPayload(table,"统一同步验证修改").toString(),id);
      fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
      for(var type:types) {
        assertEquals(0,search.search("student",new GlobalSearchRequest("统一同步验证初始",List.of(type),20,null)).total(),table+" 更新旧值");
        assertEquals(1,search.search("student",new GlobalSearchRequest("统一同步验证修改",List.of(type),20,null)).total(),table+" 更新新值");
      }
      db.jdbc.update("DELETE FROM "+table+" WHERE id=?",id);fixture.indexes.relay();client.refresh(fixture.props.getIndexAlias());
      for(var type:types) assertEquals(0,search.search("student",new GlobalSearchRequest("统一同步验证修改",List.of(type),20,null)).total(),table+" 删除");
    }
    System.out.println("REAL_ES_MAPPING_SEARCH_SYNC index="+built.path("index").asText()+" fiveTypes=PASS aliases=PASS highlight=PASS ranking=PASS CRUD=PASS");
  }
  @Test void realSearchAfterTraverses10050HitsWithoutWindowLimit() throws Exception {
    var fixture=new Fixture();var gateway=fixture.gateway;var client=fixture.client;
    gateway.createIndex(fixture.props.getIndexAlias()+"-v1");
    client.swapAlias(fixture.props.getIndexAlias(),fixture.props.getIndexAlias()+"-v1");
    for(int start=0;start<10050;start+=500) {
      var batch=new ArrayList<ProgramSearchGateway.ProgramDocument>();
      for(int n=start;n<Math.min(10050,start+500);n++) {
        var doc=GlobalSearchConverter.convert("notices",String.format("deep-%05d",n),Jsons.obj("title","深分页专用资料","content","游标验收样本"),"2026-12-15T00:00:00Z");
        batch.add(new ProgramSearchGateway.ProgramDocument(doc.id(),doc.json()));
      }
      client.bulk(fixture.props.getIndexAlias(),batch,List.of());
    }
    client.refresh(fixture.props.getIndexAlias());
    String pit=gateway.openPit();com.fasterxml.jackson.databind.JsonNode after=null;
    var found=new HashSet<String>();
    try {
      while(true) {
        var response=gateway.search("深分页专用资料",List.of(SearchBizType.ARTICLE),100,pit,after);
        pit=response.path("pit_id").asText(pit);var hits=response.path("hits").path("hits");
        int count=Math.min(100,hits.size());
        for(int n=0;n<count;n++) assertTrue(found.add(hits.get(n).path("_id").asText()));
        if(hits.size()<=100) break;after=hits.get(99).path("sort");
      }
    } finally {gateway.closePit(pit);}
    assertEquals(10050,found.size());System.out.println("REAL_ES_SEARCH_AFTER hits="+found.size()+" duplicates=0");
  }
  @Test void originalProgramSearchKeepsCaseSensitiveFiltersAndExactCodes() throws Exception {
    var props=new ElasticsearchProperties();props.setUrl(System.getenv("SEARCH_REAL_ES_URL"));props.setUsername("");
    props.setIndexAlias("program-search-it-"+UUID.randomUUID().toString());
    var client=new ElasticsearchHttpGateway(props);client.createIndex(props.getIndexAlias()+"-v1");
    client.swapAlias(props.getIndexAlias(),props.getIndexAlias()+"-v1");
    var doc=com.kaoyan.ai.converter.catalog.ProgramSearchDocument.build("english",Jsons.obj("schoolName","测试大学","major","Computer Science","programName","Computer Science","majorCode","085404","year","2026","scoreLine","350"));
    client.bulk(props.getIndexAlias(),List.of(new ProgramSearchGateway.ProgramDocument("english",doc)),List.of());client.refresh(props.getIndexAlias());
    assertEquals(0,client.search(new ProgramSearchQuery("大学",2026,"computer",null,null,null,null,1,20)).total());
    assertEquals(1,client.search(new ProgramSearchQuery("大学",2026,"Computer",null,null,null,null,1,20)).total());
    assertEquals(1,client.search(new ProgramSearchQuery("085404",2026,null,null,null,null,null,1,20)).total());
    System.out.println("REAL_ES_PROGRAM_CASE_AND_CODE PASS");
  }
  private static com.fasterxml.jackson.databind.node.ObjectNode crudPayload(String table,String marker) {
    return switch(table) {
      case "questions"->Jsons.obj("question",Jsons.obj("stem",marker+"题目"));
      case "subjects","knowledge_trees"->Jsons.obj("name",marker+"课程","nodes",List.of());
      case "notices"->Jsons.obj("title",marker+"文章","content",marker+"正文");
      case "programs"->Jsons.obj("schoolName",marker+"学校","programName",marker+"专业","major",marker+"专业","year",2026);
      default->throw new IllegalArgumentException();
    };
  }
  private static final class Fixture {
    final SearchDatabase db;
    final ElasticsearchHttpGateway client;
    final GlobalSearchGateway gateway;
    final GlobalSearchProperties props=new GlobalSearchProperties();
    final SearchIndexServiceImpl indexes;
    Fixture() throws Exception {
      db=new SearchDatabase();db.seed();
      db.jdbc.update("INSERT INTO program_catalog_archive(program_id,original_payload) VALUES ('major',?)","{\"department\":\"计算机学院\",\"directions\":\"人工智能\",\"majorCode\":\"085404\"}");
      var es=new ElasticsearchProperties();es.setUrl(System.getenv("SEARCH_REAL_ES_URL"));es.setUsername("");es.setRequestTimeoutMs(10000);
      client=new ElasticsearchHttpGateway(es);assertTrue(client.clusterReady(),"隔离 ES 未就绪");
      props.setEnabled(true);props.setSyncEnabled(true);props.setIndexAlias("university_global_search_it_"+UUID.randomUUID().toString().replace("-",""));
      var beans=new StaticListableBeanFactory(Map.of("client",client));gateway=new GlobalSearchGateway(beans.getBeanProvider(ElasticsearchHttpGateway.class),props);
      indexes=new SearchIndexServiceImpl(db.jdbc,db.ds,new TransactionTemplate(new DataSourceTransactionManager(db.ds)),db.source,gateway,props);
    }
  }
}
