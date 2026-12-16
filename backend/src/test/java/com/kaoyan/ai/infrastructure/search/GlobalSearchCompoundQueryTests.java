package com.kaoyan.ai.infrastructure.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class GlobalSearchCompoundQueryTests {
  @Test void splitsRealSchoolNamesAndAliasesWithoutCrossBoundaryTokens() {
    for(String[] pair:new String[][]{{"清华大学建筑","清华大学 建筑"},{"清华建筑","清华大学 建筑"},
        {"北大计算机","北京大学 计算机"},{"北京大学计算机","北京大学 计算机"},
        {"人大金融","中国人民大学 金融"},{"武汉大学计算机","武汉大学 计算机"},
        {"建筑清华大学","建筑 清华大学"},{"清华大学085100","清华大学 085100"},
        {"清华大学AI","清华大学 AI"}}) {
      var plan=GlobalSearchQueryPlanner.plan(pair[0],List.of("武汉大学"));
      assertEquals(pair[1],plan.text(),pair[0]);assertNotNull(plan.schoolId());
    }
  }
  @Test void longestSchoolNameWinsAndOrdinaryQueriesRemainIntact() {
    var plan=GlobalSearchQueryPlanner.plan("中国地质大学（北京）计算机",List.of("中国地质大学","中国地质大学（北京）"));
    assertEquals("中国地质大学（北京） 计算机",plan.text());
    assertEquals(GlobalSearchConverter.schoolId("中国地质大学（北京）"),plan.schoolId());
    for(String word:List.of("人工智能算法","AI","085100","不存在的学校建筑")) {
      var unchanged=GlobalSearchQueryPlanner.plan(word,List.of());
      assertEquals(word,unchanged.text());assertNull(unchanged.schoolId());
    }
  }
  @Test void queryKeepsStrictAndMatchingExactBoostsAndSchoolOwnership() {
    var body=GlobalSearchGateway.body("清华大学建筑",List.of(SearchBizType.MAJOR),20,"pit",null);
    var clauses=body.path("query").path("bool").path("must").get(0).path("bool").path("should");
    assertEquals("清华大学建筑",clauses.get(1).path("term").path("title.keyword").path("value").asText());
    var searches=new ArrayList<String>();
    for(var clause:clauses) if(clause.has("multi_match")) {
      assertEquals("and",clause.path("multi_match").path("operator").asText());
      searches.add(clause.path("multi_match").path("query").asText());
    }
    assertEquals(List.of("清华大学建筑","清华大学 建筑"),searches);
    assertTrue(body.path("query").path("bool").path("filter").toString().contains(GlobalSearchConverter.schoolId("清华大学")));
    assertTrue(body.has("highlight"));assertTrue(body.has("pit"));assertFalse(body.has("from"));
  }
  @Test void partialSchoolNamesPreserveAmbiguityAndFullNamesRemainPrecise() {
    var schools=List.of("西南大学","西南交通大学","西南科技大学","西南交通大学希望学院","北京大学");
    var ambiguous=GlobalSearchQueryPlanner.plan("西南计算机",schools);
    assertEquals("西南 计算机",ambiguous.text());assertNull(ambiguous.schoolId());
    assertEquals(4,ambiguous.schoolIds().size());
    assertFalse(ambiguous.schoolIds().contains(GlobalSearchConverter.schoolId("北京大学")));
    assertEquals(ambiguous,GlobalSearchQueryPlanner.plan("西南 计算机",schools));
    assertEquals("计算机 西南",GlobalSearchQueryPlanner.plan("计算机西南",schools).text());
    var precise=GlobalSearchQueryPlanner.plan("西南大学计算机",schools);
    assertEquals(List.of(GlobalSearchConverter.schoolId("西南大学")),precise.schoolIds());
    var longer=GlobalSearchQueryPlanner.plan("西南交通计算机",schools);
    assertEquals("西南交通 计算机",longer.text());assertEquals(2,longer.schoolIds().size());
    assertEquals("西南",GlobalSearchQueryPlanner.plan("西南",schools).text());
    assertTrue(GlobalSearchQueryPlanner.plan("西南",schools).schoolIds().isEmpty());
  }
  @Test @EnabledIfEnvironmentVariable(named="SEARCH_REAL_COMPOUND",matches="true")
  void realExistingIndexFindsJoinedQueriesWithoutOtherSchoolMajors() {
    var gateway=realFixture().gateway();
    for(String[] sample:new String[][]{{"清华大学建筑","清华大学 建筑","清华大学"},
        {"北大计算机","北京大学 计算机","北京大学"},{"武汉大学计算机","武汉大学 计算机","武汉大学"}}) {
      var joined=collect(gateway,sample[0],sample[2]);var spaced=collect(gateway,sample[1],sample[2]);
      assertFalse(joined.isEmpty(),sample[0]);assertEquals(spaced,joined,sample[0]);
      System.out.println("REAL_COMPOUND_PASS query="+sample[0]+" hits="+joined.size()+" wrongSchool=0");
    }
    String pit=gateway.openPit();
    try {
      assertEquals(0,gateway.search("清华大学不存在专业词甲乙丙",List.of(SearchBizType.MAJOR),20,pit,null)
          .path("hits").path("total").path("value").asLong());
    } finally {gateway.closePit(pit);}
  }
  @Test @EnabledIfEnvironmentVariable(named="SEARCH_REAL_COMPOUND",matches="true")
  void realPartialSchoolQueryIncludesAllMatchingSchoolsWithoutGuessingOne() {
    var fixture=realFixture();var gateway=fixture.gateway();
    var allowed=new HashSet<String>();fixture.schools().stream().filter(n->n.startsWith("西南"))
        .map(GlobalSearchConverter::schoolId).forEach(allowed::add);
    var joined=collect(gateway,"西南计算机",allowed);
    var spaced=collect(gateway,"西南 计算机",allowed);
    var reversed=collect(gateway,"计算机西南",allowed);
    var exact=collect(gateway,"西南大学计算机","西南大学");
    assertFalse(exact.isEmpty());assertEquals(spaced,joined);assertEquals(joined,reversed);
    assertTrue(joined.containsAll(exact));assertTrue(joined.size()>exact.size());
    System.out.println("REAL_PARTIAL_SCHOOL_PASS partial="+joined.size()+" exact="+exact.size()+" outsidePrefix=0");
    String pit=gateway.openPit();
    try {
      assertEquals(0,gateway.search("西南不存在专业词甲乙丙",List.of(SearchBizType.MAJOR),20,pit,null)
          .path("hits").path("total").path("value").asLong());
    } finally {gateway.closePit(pit);}
  }
  private record RealFixture(GlobalSearchGateway gateway,List<String> schools) {}
  private static RealFixture realFixture() {
    var props=new ElasticsearchProperties();props.setUrl(System.getenv("ES_URL"));
    props.setUsername(System.getenv("ES_USERNAME"));props.setPassword(System.getenv("ES_PASSWORD"));props.setCaCert(System.getenv("ES_CA_CERT"));
    var client=new ElasticsearchHttpGateway(props);
    var globals=new GlobalSearchProperties();globals.setEnabled(true);
    var response=client.request("POST","/university_global_search/_search",com.kaoyan.ai.common.util.Jsons.obj(
        "size",2000,"track_total_hits",true,"query",com.kaoyan.ai.common.util.Jsons.obj("term",com.kaoyan.ai.common.util.Jsons.obj("bizType","SCHOOL")),"_source",List.of("title")),10000,false);
    SearchResponseValidator.hits(response);
    var names=new ArrayList<String>();for(var hit:response.path("hits").path("hits")) names.add(hit.path("_source").path("title").asText());
    assertEquals(response.path("hits").path("total").path("value").asLong(),names.size(),"school fixture must be complete");
    var source=mock(GlobalSearchSource.class);when(source.schoolNames()).thenReturn(names);
    var beans=new StaticListableBeanFactory(Map.of("client",client));
    var gateway=new GlobalSearchGateway(beans.getBeanProvider(ElasticsearchHttpGateway.class),globals,new GlobalSearchQueryPlanner(source));
    return new RealFixture(gateway,names);
  }
  private static Set<String> collect(GlobalSearchGateway gateway,String keyword,String school) {
    return collect(gateway,keyword,Set.of(GlobalSearchConverter.schoolId(school)));
  }
  private static Set<String> collect(GlobalSearchGateway gateway,String keyword,Set<String> schools) {
    String pit=gateway.openPit();com.fasterxml.jackson.databind.JsonNode after=null;var ids=new HashSet<String>();
    try {
      while(true) {
        var response=gateway.search(keyword,List.of(SearchBizType.MAJOR),20,pit,after);
        pit=response.path("pit_id").asText(pit);var hits=response.path("hits").path("hits");
        int size=Math.min(20,hits.size());
        for(int n=0;n<size;n++) {
          var hit=hits.get(n);assertTrue(ids.add(hit.path("_id").asText()),"duplicate page result");
          assertTrue(schools.contains(hit.path("_source").path("parentId").asText()),"unexpected school: "+hit.path("_source").path("title"));
          assertTrue(hit.path("highlight").toString().contains("<mark>"));
        }
        if(hits.size()<=20) {assertEquals(response.path("hits").path("total").path("value").asLong(),ids.size());return ids;}
        after=hits.get(19).path("sort");
      }
    } finally {gateway.closePit(pit);}
  }
}
