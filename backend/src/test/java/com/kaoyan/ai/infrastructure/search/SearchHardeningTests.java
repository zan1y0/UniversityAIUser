package com.kaoyan.ai.infrastructure.search;

import static org.junit.jupiter.api.Assertions.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.catalog.ProgramSearchDocument;
import org.junit.jupiter.api.Test;

class SearchHardeningTests {
  @Test void archiveFieldsAndCurrentValuesUseOneExtraction() {
    var doc = ProgramSearchDocument.build("p1", Jsons.parse("{\"schoolName\":\"新名称\",\"year\":\"2026\",\"scoreLine\":\"350.5\"}"),
        Jsons.parse("{\"schoolName\":\"旧名称\",\"department\":\"学院\",\"directions\":\"人工智能\",\"majorCode\":\"085404\"}"));
    assertEquals("新名称", doc.path("schoolName").asText());
    assertEquals("学院", doc.path("college").asText());
    assertEquals("人工智能", doc.path("researchDirection").asText());
    assertEquals("085404", doc.path("programCode").asText());
    assertEquals(2026, doc.path("year").asInt());
    assertEquals(350.5, doc.path("scoreLine").asDouble());
    assertFalse(doc.path("program").has("department"));
  }
  @Test void invalidNumbersAreRejectedRatherThanDropped() {
    for (String value : new String[]{"bad", "2026.5", "9999999999999999999999"})
      assertThrows(IllegalArgumentException.class, () -> ProgramSearchDocument.build("p", Jsons.obj("year", value)));
    assertThrows(IllegalArgumentException.class, () -> ProgramSearchDocument.build("p", Jsons.obj("scoreLine", "NaN")));
  }
  @Test void refusesPartialAndMalformedSearchResponses() {
    for (String text : new String[]{"{}", "{\"timed_out\":true}",
        "{\"timed_out\":false,\"_shards\":{\"failed\":1},\"hits\":{\"total\":{\"value\":1,\"relation\":\"eq\"},\"hits\":[]}}",
        "{\"timed_out\":false,\"_shards\":{\"failed\":0},\"hits\":{\"total\":{\"value\":10000,\"relation\":\"gte\"},\"hits\":[]}}"})
      assertThrows(SearchUnavailableException.class, () -> SearchResponseValidator.hits(Jsons.parse(text)));
    assertDoesNotThrow(() -> SearchResponseValidator.hits(Jsons.parse("{\"timed_out\":false,\"_shards\":{\"failed\":0},\"hits\":{\"total\":{\"value\":0,\"relation\":\"eq\"},\"hits\":[]}}")));
  }
  @Test void checksEveryBulkItemEvenWhenErrorsIsFalse() {
    assertThrows(SearchUnavailableException.class, () -> SearchResponseValidator.bulk(Jsons.obj(), 1));
    assertThrows(SearchBulkException.class, () -> SearchResponseValidator.bulk(Jsons.parse("{\"errors\":false,\"items\":[{\"index\":{\"_id\":\"p\",\"status\":400}}]}"), 1));
    assertThrows(SearchUnavailableException.class, () -> SearchResponseValidator.bulk(Jsons.parse("{\"errors\":false,\"items\":[]}"), 1));
    assertDoesNotThrow(() -> SearchResponseValidator.bulk(Jsons.parse("{\"errors\":false,\"items\":[{\"delete\":{\"_id\":\"p\",\"status\":404,\"result\":\"not_found\"}}]}"), 1));
  }
}
