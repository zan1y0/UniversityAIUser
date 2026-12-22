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
    when(db.publicGet("programs", target)).thenReturn(obj("id", target,
        "major", target.startsWith("clinical") ? "临床医学" : "人工智能"));
    var subjectIds = new java.util.ArrayList<>(ProfessionalCategories.subjectIds(discipline));
    var decoyIds = new java.util.ArrayList<>(
        ProfessionalCategories.subjectIds(discipline.equals("computer") ? "clinicalMedicine" : "computer"));
    var rows = new java.util.ArrayList<com.fasterxml.jackson.databind.node.ObjectNode>();
    for (int index = 0; index < Math.min(2, subjectIds.size()); index++)
      rows.add(obj("id", subjectIds.get(index), "scope", "discipline", "discipline", discipline,
          "order", index, "bookIds", arr()));
    rows.add(obj("id", "legacy", "programId", target, "discipline", discipline, "year", year, "bookIds", arr()));
    if (!decoyIds.isEmpty())
      rows.add(obj("id", decoyIds.get(0), "scope", "discipline",
          "discipline", discipline.equals("computer") ? "clinicalMedicine" : "computer", "bookIds", arr()));
    when(db.list("subjects", "public")).thenReturn(rows);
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
    var clinical = subjects("clinical-program", 2026, "clinicalMedicine");
    assertEquals(2, clinical.size());
    assertEquals(
        new java.util.ArrayList<>(ProfessionalCategories.subjectIds("clinicalMedicine")).get(0),
        clinical.get(0).path("id").asText());
    assertFalse(computer.toString().contains("legacy"));
    assertFalse(computer.toString().contains("clinical"));
  }

  @Test void legacyProgramParameterCannotMisclassifyMedicineAsComputer() {
    assertThrows(ApiException.class, () -> subjects("clinical-program", 2026, "computer"));
  }

  @Test void classificationUsesMajorAndCodeAndNeverSchoolOrYear() {
    for (String name : List.of("人工智能", "软件工程", "计算机科学与技术", "计算机技术", "网络安全", "信息安全"))
      assertEquals("computer", ProfessionalCategories.classify(obj("major", name, "schoolName", "医学大学", "year", 2030)));
    assertEquals("clinicalMedicine", ProfessionalCategories.classify(obj("major", "临床医学")));
    assertEquals("education", ProfessionalCategories.classify(obj("major", "教育心理学")));
    assertEquals("finance", ProfessionalCategories.classify(obj("major", "金融学")));
    assertEquals("computer", ProfessionalCategories.classify(obj("major", "智能方向", "programName", "085410 智能方向 · 学院")));
    assertEquals("materialsChemical", ProfessionalCategories.classify(obj("major", "材料与化工", "programName", "材料与化工 · 人工智能学院")));
    assertEquals("clinicalMedicine", ProfessionalCategories.classify(obj("major", "临床医学", "programName", "100201 临床医学 · 医学院")));
    assertEquals("educationMaster", ProfessionalCategories.classify(obj("major", "学科教学", "programName", "045101 学科教学 · 教育学院")));
    assertEquals("law", ProfessionalCategories.classify(obj("major", "法律（非法学）", "programName", "035101 法律（非法学） · 法学院")));
    assertEquals("computer", ProfessionalCategories.classify(obj("major", "人工智能", "programName", "089901 人工智能 · 交叉学院")));
    assertEquals("computer", ProfessionalCategories.classify(obj("major", "数据科学", "programName", "0259S1 数据科学 · 统计学院")));
    assertEquals("aerospaceDefense", ProfessionalCategories.classify(obj("major", "智能无人系统", "programName", "089902 智能无人系统 · 交叉学院")));
  }
}
