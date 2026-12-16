package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.model.search.query.GlobalSearchRequest;
import com.kaoyan.ai.service.search.impl.GlobalSearchServiceImpl;
import com.kaoyan.ai.service.catalog.CatalogService;
import org.junit.jupiter.api.Test;
import java.util.*;

class GlobalSearchServiceTests {
  @Test void allFiveTypeFiltersAndDatabasePermissionChecksRun() throws Exception {
    var db=new SearchDatabase();db.seed();
    var gateway=mock(GlobalSearchGateway.class);when(gateway.openPit()).thenReturn("pit");
    var catalog=mock(CatalogService.class);
    var service=new GlobalSearchServiceImpl(gateway,new SearchCursorCodec(""),db.source,catalog);
    var docs=new ArrayList<com.kaoyan.ai.model.search.dto.GlobalSearchDocument>();
    for(String[] row:new String[][]{{"questions","question"},{"subjects","course"},{"notices","article"},{"programs","major"}})
      docs.add(db.source.document(db.source.current(row[0],row[1])));
    docs.add(db.source.school("北京大学"));
    for(var doc:docs) {
      when(gateway.search(anyString(),eq(List.of(doc.bizType())),eq(20),eq("pit"),isNull())).thenReturn(Jsons.obj("hits",Jsons.obj("total",Jsons.obj("value",1),"hits",Jsons.arr().add(Jsons.obj("_id",doc.id(),"_source",doc.json(),"sort",Jsons.arr().add(1).add(doc.id()),"highlight",Jsons.obj("title",List.of("<mark>人工智能</mark>资料")))))));
      var page=service.search("student",new GlobalSearchRequest("人工智能",List.of(doc.bizType()),20,null));
      assertEquals(doc.bizType(),page.items().get(0).bizType());
      assertTrue(page.items().get(0).highlight().get("title").get(0).contains("<mark>"));
      assertFalse(page.hasMore());
    }
    var original=docs.stream().filter(d->d.bizType()==SearchBizType.ARTICLE).findFirst().orElseThrow();
    db.jdbc.update("UPDATE notices SET owner_id='private' WHERE id='article'");
    ApiException denied=assertThrows(ApiException.class,()->service.search("student",new GlobalSearchRequest("人工智能",List.of(SearchBizType.ARTICLE),20,null)));
    assertEquals(503,denied.status());
    assertThrows(ApiException.class,()->service.detail(SearchBizType.ARTICLE,original.bizId(),"notices",null,1));
  }
  @Test void detailUsesDatabaseAndDoesNotExposeQuestionAnswer() throws Exception {
    var db=new SearchDatabase();db.seed();
    var catalog=mock(CatalogService.class);
    when(catalog.displayQuestion(any())).thenAnswer(call->((com.fasterxml.jackson.databind.JsonNode)call.getArgument(0)).path("question").deepCopy());
    when(catalog.publicTree(any())).thenAnswer(call->call.getArgument(0));
    var service=new GlobalSearchServiceImpl(mock(GlobalSearchGateway.class),new SearchCursorCodec(""),db.source,catalog);
    var question=service.detail(SearchBizType.QUESTION,"question","questions",null,1);
    assertFalse(question.toString().contains("SECRET"));assertTrue(question.path("data").has("stem"));
    assertEquals("人工智能课程",service.detail(SearchBizType.COURSE,"course","subjects",null,1).path("data").path("name").asText());
    assertEquals("真实通知正文",service.detail(SearchBizType.ARTICLE,"article","notices",null,1).path("data").path("content").asText());
    var major=service.detail(SearchBizType.MAJOR,"major","programs",null,1);
    assertEquals(2026,major.path("data").path("year").asInt());
    assertEquals("北京大学",service.detail(SearchBizType.SCHOOL,major.path("parentId").asText(),"schools",null,1).path("data").path("name").asText());
    assertThrows(ApiException.class,()->service.detail(SearchBizType.MAJOR,"major","programs","wrong-school",1));
    assertThrows(ApiException.class,()->service.detail(SearchBizType.COURSE,"course","users",null,1));
  }
}
