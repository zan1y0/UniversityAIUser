package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.impl.CatalogServiceImpl;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProfessionalCourseBindingTests {
  private JsonNode subjects(String target, int year) {
    var db = mock(RecordRepository.class);
    when(db.publicGet("programs", target)).thenReturn(obj("id", target));
    when(db.list("subjects", "public")).thenReturn(List.of(
        obj("id", "a", "programId", "school-a-program", "discipline", "computer", "year", 2026, "bookIds", arr()),
        obj("id", "b", "programId", "school-b-program", "discipline", "computer", "year", 2026, "bookIds", arr()),
        obj("id", "old", "programId", "school-a-program", "discipline", "computer", "year", 2025, "bookIds", arr()),
        obj("id", "other", "programId", "school-a-program", "discipline", "medicine", "year", 2026, "bookIds", arr())));
    var service = new CatalogServiceImpl(db, null, null);
    return service.execute("op031", new DomainContext("student", Map.of(),
        obj("programId", target, "discipline", "computer", "year", year), obj())).path("items");
  }

  @Test void returnsOnlySubjectsBoundToSelectedProgramAndYear() {
    var result = subjects("school-a-program", 2026);
    assertEquals(1, result.size());
    assertEquals("a", result.get(0).path("id").asText());
  }

  @Test void missingBindingNeverFallsBackToAnotherSchool() {
    assertTrue(subjects("unconfigured-program", 2026).isEmpty());
  }

  @Test void missingYearNeverFallsBackToAnotherYear() {
    assertTrue(subjects("school-a-program", 2027).isEmpty());
  }
}
