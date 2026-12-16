package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.impl.CatalogServiceImpl;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProfessionalCourseBindingTests {
  private JsonNode subjects(String target, int year, String discipline) {
    var db = mock(RecordRepository.class);
    when(db.publicGet("programs", target)).thenReturn(obj("id", target, "major", target.equals("medicine") ? "临床医学" : "人工智能"));
    when(db.list("subjects", "public")).thenReturn(List.of(
        obj("id", "a", "scope", "discipline", "discipline", "computer", "order", 0, "bookIds", arr()),
        obj("id", "b", "scope", "discipline", "discipline", "computer", "order", 1, "bookIds", arr()),
        obj("id", "legacy", "programId", target, "discipline", "computer", "year", year, "bookIds", arr()),
        obj("id", "med", "scope", "discipline", "discipline", "medicine", "bookIds", arr())));
    var query = obj("discipline", discipline);
    if (!target.isBlank()) query.put("programId", target).put("year", year);
    return new CatalogServiceImpl(db, null, null).execute("op031", new DomainContext("student", Map.of(), query, obj())).path("items");
  }

  @Test void sameCategorySharesIdenticalSubjectsAcrossSchoolsAndYears() {
    var first = subjects("school-a-ai", 2026, "computer");
    assertEquals(2, first.size());
    assertEquals(first, subjects("school-b-software", 2030, "computer"));
    assertEquals(first, subjects("", 0, "computer"));
  }

  @Test void categoriesStaySeparateAndLegacySchoolConfigurationsAreNotShared() {
    var computer = subjects("", 0, "computer");
    var medicine = subjects("medicine", 2026, "medicine");
    assertEquals(1, medicine.size());
    assertEquals("med", medicine.get(0).path("id").asText());
    assertFalse(computer.toString().contains("legacy"));
    assertFalse(computer.toString().contains("med"));
  }

  @Test void legacyProgramParameterCannotMisclassifyMedicineAsComputer() {
    assertThrows(ApiException.class, () -> subjects("medicine", 2026, "computer"));
  }

  @Test void classificationUsesMajorAndCodeAndNeverSchoolOrYear() {
    for (String name : List.of("人工智能", "软件工程", "计算机科学与技术", "计算机技术"))
      assertEquals("computer", ProfessionalCategories.classify(obj("major", name, "schoolName", "医学大学", "year", 2030)));
    assertEquals("medicine", ProfessionalCategories.classify(obj("major", "临床医学")));
    assertEquals("education", ProfessionalCategories.classify(obj("major", "教育心理学")));
    assertEquals("economicsManagement", ProfessionalCategories.classify(obj("major", "金融学")));
    assertEquals("computer", ProfessionalCategories.classify(obj("major", "智能方向", "programName", "085410 智能方向 · 学院")));
    assertEquals("", ProfessionalCategories.classify(obj("major", "材料与化工", "programName", "材料与化工 · 人工智能学院")));
  }
}
