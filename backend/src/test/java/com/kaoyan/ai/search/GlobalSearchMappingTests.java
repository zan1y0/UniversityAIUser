package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.search.*;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import org.junit.jupiter.api.Test;

class GlobalSearchMappingTests {
  @Test void fiveBusinessTypesUseRealSourcesAndUniqueIdsWithoutAnswers() throws Exception {
    var db=new SearchDatabase();db.seed();
    var types=new java.util.HashSet<SearchBizType>();
    for(String[] entry:new String[][]{{"programs","major"},{"questions","question"},{"subjects","course"},{"notices","article"}}) {
      var doc=db.source.document(db.source.current(entry[0],entry[1]));types.add(doc.bizType());
      assertFalse(doc.json().toString().contains("SECRET"));
    }
    types.add(db.source.school("北京大学").bizType());
    assertEquals(5,types.size());
    assertEquals(GlobalSearchConverter.schoolId("北京大学"),db.source.document(db.source.current("programs","major")).parentId());
    assertNotEquals(GlobalSearchConverter.convert("subjects","same",Jsons.obj("name","课程"),"2026-01-01T00:00:00Z").id(),
        GlobalSearchConverter.convert("notices","same",Jsons.obj("title","文章"),"2026-01-01T00:00:00Z").id());
    assertNotNull(db.source.document(db.source.current("knowledge_trees","math:math1:2027")));
  }
  @Test void unpublishedAndPrivateDataNeverBecomeSearchDocuments() throws Exception {
    var db=new SearchDatabase();
    db.insert("notices","private","other","{\"title\":\"隐私\"}");
    assertNull(db.source.document(db.source.current("notices","private")));
    assertNull(GlobalSearchConverter.convert("questions","q",Jsons.parse("{\"question\":{\"stem\":\"draft\",\"status\":\"draft\"}}"),"2026-01-01T00:00:00Z"));
    assertNull(GlobalSearchConverter.convert("notices","n",Jsons.obj("status","withdrawn"),"2026-01-01T00:00:00Z"));
  }
  @Test void cjkVocabularySamplesAndFieldTypesAreExplicit() {
    for(String[] sample:new String[][]{{"北京大学","北大"},{"中国人民大学","人大"},{"计算机科学与技术","计科"},{"人工智能","AI"}})
      assertTrue(SearchVocabulary.expand(sample[0]).contains(sample[1]));
    var mapping=GlobalSearchMapping.build().path("mappings").path("properties");
    assertEquals("keyword",mapping.path("programCode").path("type").asText());
    assertEquals("date",mapping.path("updatedAt").path("type").asText());
    assertEquals("cjk",mapping.path("content").path("analyzer").asText());
    var body=GlobalSearchGateway.body("085404",java.util.List.of(SearchBizType.MAJOR),20,"pit",null);
    assertTrue(body.toString().contains("programCode"));assertTrue(body.toString().contains("match_phrase"));
    assertTrue(body.toString().contains("title.keyword"));assertTrue(body.toString().contains("PUBLISHED"));
    assertFalse(body.has("from"));
  }
  @Test void cursorsAreBoundToUserAndQueryAndAreTamperResistant() {
    var codec=new SearchCursorCodec("01234567890123456789012345678901");
    String token=codec.encode("pit",Jsons.arr().add(1).add("id"),"userA:query",10020);
    assertEquals(10020,codec.decode(token,"userA:query").path("seen").asLong());
    assertThrows(com.kaoyan.ai.common.exception.ApiException.class,()->codec.decode(token,"userB:query"));
    assertThrows(com.kaoyan.ai.common.exception.ApiException.class,()->codec.decode("x"+token,"userA:query"));
  }
}
