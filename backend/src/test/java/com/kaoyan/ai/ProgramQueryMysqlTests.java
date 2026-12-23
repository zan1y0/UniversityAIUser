/**
 * 文件说明：真实 MySQL 院校目录查询及避免全量负载扫描的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.kaoyan.ai.repository.catalog.ProgramQueryRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * 显式连接本机 MySQL；测试行全部回滚，不启动业务后台任务。
 * 真实 MySQL 院校目录查询及避免全量负载扫描的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code ProgramQueryRepository queries}；{@code RecordRepository records}；{@code JdbcTemplate jdbc}。</p>
 */
@EnabledIfSystemProperty(named = "mysql.integration", matches = "true")
@SpringBootTest(classes = ProgramQueryMysqlTests.Config.class)
@ActiveProfiles("mysql")
class ProgramQueryMysqlTests {
  @Test
  @Transactional
  void scoreGapTierFiltersCountAndPageWithoutSchoolDifficulty() {
    String major = "分差梯度" + UUID.randomUUID();
    for (Integer line : java.util.Arrays.asList(351, 350, 331, 330, 311, 310, 300, null)) {
      String id = UUID.randomUUID().toString();
      records.create("programs", id, "public", obj("id", id, "year", 2099, "major", major,
          "difficulty", "hard", "scoreLine", line));
    }
    assertEquals(6, queries.search(obj("year", 2099, "major", major, "score", 340, "scoreGap", true))
        .path("total").asInt());
    for (String tier : java.util.List.of("hard", "medium", "easy")) {
      var first = queries.search(obj("year", 2099, "major", major, "score", 340,
          "scoreGap", true, "difficulty", tier, "pageSize", 1));
      var second = queries.search(obj("year", 2099, "major", major, "score", 340,
          "scoreGap", true, "difficulty", tier, "pageSize", 1, "page", 2));
      assertEquals(2, first.path("total").asInt());
      var firstRow = first.path("items").get(0);
      var secondRow = second.path("items").get(0);
      assertEquals(tier, firstRow.path("difficulty").asText());
      assertEquals(tier, secondRow.path("difficulty").asText());
      assertEquals(switch (tier) {
        case "hard" -> java.util.Set.of(350, 331);
        case "medium" -> java.util.Set.of(330, 311);
        default -> java.util.Set.of(310, 300);
      }, java.util.Set.of(firstRow.path("scoreLine").asInt(), secondRow.path("scoreLine").asInt()));
    }
  }

  /**
   * 当前数据库集成测试的 Spring 依赖配置。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @MapperScan("com.kaoyan.ai.mapper")
  @Import({ProgramQueryRepository.class, RecordRepository.class})
  static class Config {}

  @Autowired ProgramQueryRepository queries;
  @Autowired RecordRepository records;
  @Autowired JdbcTemplate jdbc;
  @Autowired org.apache.ibatis.session.SqlSessionFactory sessions;

  @Test
  void filteredCountAndPageUseCoveringIndex() { // 验证筛选计数和分页查询使用覆盖索引。
    var parameters = new java.util.HashMap<String, Object>();
    parameters.put("year", 2026);
    parameters.put("major", "计算机技术");
    parameters.put("score", 340.0);
    parameters.put("limit", 20);
    parameters.put("offset", 0L);
    for (String method : java.util.List.of("count", "page")) {
      var bound = sessions.getConfiguration().getMappedStatement(
          "com.kaoyan.ai.mapper.catalog.ProgramQueryMapper." + method).getBoundSql(parameters);
      Object[] args = bound.getParameterMappings().stream()
          .map(mapping -> parameters.get(mapping.getProperty())).toArray();
      var plan = jdbc.queryForList("EXPLAIN " + bound.getSql(), args);
      assertTrue(plan.stream().anyMatch(row -> "programs".equals(row.get("table"))
          && "ix_programs_public_year_page".equals(row.get("key"))
          && row.get("Extra").toString().contains("Using index")), plan.toString());
    }
  }

  @Test
  void personalizedRecommendationWithActualSichuanCatalog() {
    var input = obj("undergraduateSchool", "四川师范大学", "undergraduateMajor", "软件工程", "year", 2026,
        "estimatedScore", 399, "difficulty", "easy", "regions", arr("四川"), "studyMode", "全日制", "mathExam", "math1", "scoreScale", 500,
        "page", 1, "pageSize", 20);
    var data = queries.recommendationData(2026,
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateMajors(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateCodes(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateRegions(input));
    var strict = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(input, data.programs(), data.originals());
    var noMath = input.deepCopy().put("mathExam", "any");
    var studyOnly = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(noMath, data.programs(), data.originals());
    var noStudyMode = input.deepCopy(); noStudyMode.remove("studyMode");
    var mathOnly = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(noStudyMode, data.programs(), data.originals());
    var open = noMath.deepCopy(); open.remove("studyMode");
    var recommended = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(open, data.programs(), data.originals());
    System.out.printf("Actual Sichuan: candidates=%d archives=%d strict=%s studyOnly=%s mathOnly=%s open=%s page1=%d%n",
        data.programs().size(), data.originals().size(), strict.path("total"), studyOnly.path("total"), mathOnly.path("total"), recommended.path("total"), recommended.path("items").size());
    assertFalse(recommended.path("items").isEmpty());
    assertTrue(recommended.path("total").asInt() >= strict.path("total").asInt());
    var tierCounts = recommended.path("tierCounts");
    int tierTotal = 0; for (var count : tierCounts) tierTotal += count.asInt();
    assertEquals(recommended.path("total").asInt(), tierTotal);
    for (var item : recommended.path("items")) {
      assertEquals("四川", item.path("program").path("region").asText());
      assertEquals(2026, item.path("program").path("year").asInt());
      assertEquals(4, item.path("factors").size());
      assertFalse(item.path("reasons").isEmpty());
      assertTrue(item.has("risks"));
      assertTrue(item.has("missingFields"));
    }
    var next = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(open.deepCopy().put("page", 2), data.programs(), data.originals());
    if (recommended.path("total").asInt() > 20) {
      assertFalse(next.path("items").isEmpty());
      var firstIds = new java.util.HashSet<String>();
      recommended.path("items").forEach(row -> firstIds.add(row.path("program").path("id").asText()));
      next.path("items").forEach(row -> assertFalse(firstIds.contains(row.path("program").path("id").asText())));
    }
  }

  @Test
  void personalizedRecommendationWithVerifiedExamSubjects() {
    var input = obj("undergraduateSchool", "四川师范大学", "undergraduateMajor", "软件工程", "year", 2026,
        "estimatedScore", 399, "difficulty", "easy", "regions", arr("北京"), "studyMode", "全日制", "mathExam", "math1", "scoreScale", 500,
        "page", 1, "pageSize", 20);
    var data = queries.recommendationData(2026,
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateMajors(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateCodes(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateRegions(input));
    var recommended = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(input, data.programs(), data.originals());
    System.out.printf("Actual Beijing: candidates=%d archives=%d strict=%s page1=%d%n", data.programs().size(),
        data.originals().size(), recommended.path("total"), recommended.path("items").size());
    assertFalse(recommended.path("items").isEmpty());
    for (var item : recommended.path("items")) {
      assertEquals("北京", item.path("program").path("region").asText());
      assertEquals("全日制", item.path("studyMode").asText());
      assertTrue(java.util.regex.Pattern.compile("(?<![0-9])301(?![0-9])|数学[（(]一[）)]")
          .matcher(item.path("examSubjects").asText()).find());
      assertEquals(4, item.path("factors").size());
      assertFalse(item.path("reasons").isEmpty());
      System.out.printf("Verified: %s | %s | tier=%s matchScore=%s reference=%s%n",
          item.path("program").path("schoolName").asText(), item.path("program").path("programName").asText(),
          item.path("tier").asText(), item.path("matchScore"), item.path("referenceScore"));
    }
  }

  @Test
  void regionalPersonalizedRecommendationStaysFastWithoutCache() {
    var input = obj("undergraduateMajor", "软件工程", "year", 2026, "estimatedScore", 340,
        "difficulty", "medium", "regions", arr("四川"), "studyMode", "全日制", "mathExam", "math1", "scoreScale", 500);
    long start = System.nanoTime();
    var data = queries.recommendationData(2026,
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateMajors(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateCodes(input),
        com.kaoyan.ai.service.catalog.SchoolRecommendations.candidateRegions(input));
    var result = com.kaoyan.ai.service.catalog.SchoolRecommendations.recommend(input, data.programs(), data.originals());
    System.out.printf("Regional recommendation candidates=%d results=%d elapsedMs=%.1f%n", data.programs().size(),
        result.path("total").asInt(), (System.nanoTime() - start) / 1_000_000.0);
    assertFalse(data.programs().isEmpty());
    assertTrue(System.nanoTime() - start < Duration.ofSeconds(10).toNanos(), "Regional recommendation must fit the HTTP deadline");
  }

  @Test
  void recommendationQueryStaysFastWithoutCache() { // 验证关闭缓存后推荐查询仍符合性能要求。
    long start = System.nanoTime();
    var data = queries.recommendationData(2026, java.util.List.of("计算机技术"),
        java.util.List.of("0812", "0835", "0839", "085404", "085405", "085410", "085411", "085412", "1405"));
    System.out.printf("推荐候选验证 rows=%d originals=%d elapsedMs=%.1f%n", data.programs().size(),
        data.originals().size(), (System.nanoTime() - start) / 1_000_000.0);
    assertFalse(data.programs().isEmpty());
    assertTrue(System.nanoTime() - start < Duration.ofSeconds(5).toNanos(), "推荐候选读取应在 5 秒内完成");
  }

  /**
   * 验证目录筛选、分页和归属隔离保持原查询语义。
   */
  @Test
  @Transactional
  void filtersPageAndOwnerIsolationPreserveOriginalSemantics() { // 验证目录筛选、分页和归属隔离保持原查询语义。
    String suffix = UUID.randomUUID().toString();
    String major = "测试%_Ab" + suffix;
    for (int i = 0; i < 6; i++) {
      String id = UUID.randomUUID().toString();
      records.create("programs", id, i == 5 ? "private-query-test" : "public",
          obj("id", id, "year", 2099, "major", i == 4 ? major.toLowerCase() : major,
              "region", i == 3 ? "江苏" : "上海", "difficulty", i == 2 ? "hard" : "medium",
              "scoreLine", i == 0 ? null : i == 1 ? 340 : 360));
    }
    var all = queries.search(obj("year", 2099, "major", major));
    assertEquals(4, all.path("total").asInt());
    var first = queries.search(obj("year", 2099, "major", major, "pageSize", 2));
    var second = queries.search(obj("year", 2099, "major", major, "page", 2, "pageSize", 2));
    assertEquals(2, first.path("items").size());
    assertEquals(2, second.path("items").size());
    assertNotEquals(first.path("items").get(0).path("id"), second.path("items").get(0).path("id"));
    var limited = queries.search(obj("year", 2099, "major", major, "region", "上海",
        "difficulty", "medium", "score", 340));
    assertEquals(2, limited.path("total").asInt()); // 保留缺线，包含恰好等于参考分。
    assertEquals(1, queries.search(obj("year", 2099, "major", major, "score", 339)).path("total").asInt());
    var beyond = queries.search(obj("year", 2099, "major", major, "page", 100));
    assertEquals(4, beyond.path("total").asInt());
    assertTrue(beyond.path("items").isEmpty());
    records.replace("programs", first.path("items").get(0).path("id").asText(), "public",
        obj("year", 2098, "major", major));
    assertEquals(3, queries.search(obj("year", 2099, "major", major)).path("total").asInt());
    assertEquals(1, queries.search(obj("year", 2098, "major", major)).path("total").asInt());
    records.create("programs", UUID.randomUUID().toString(), "public",
        obj("year", 2097, "major", major, "scoreLine", 340.123456));
    assertEquals(0, queries.search(obj("year", 2097, "major", major, "score", 340.123455))
        .path("total").asInt());
    assertEquals(1, queries.search(obj("year", 2097, "major", major, "score", 340.123456))
        .path("total").asInt());
  }

  /**
   * 验证学校筛选与学校下拉列表由 V27 生成列提供，且保持原 String.contains 语义。
   */
  @Test
  @Transactional
  void schoolFilterAndSchoolOptionsUseGeneratedColumn() { // 验证学校筛选与学校下拉列表由 V27 生成列提供，且保持原 String.contains 语义。
    String major = "测试学校筛选" + UUID.randomUUID();
    for (String schoolName : java.util.List.of("东南大学", "东南大学九龙湖校区", "南京大学")) {
      String id = UUID.randomUUID().toString();
      records.create("programs", id, "public",
          obj("id", id, "year", 2099, "major", major, "schoolName", schoolName));
    }
    String noSchoolId = UUID.randomUUID().toString();
    records.create("programs", noSchoolId, "public", obj("id", noSchoolId, "year", 2099, "major", major));

    assertEquals(2, queries.search(obj("year", 2099, "school", "东南大学")).path("total").asInt());
    assertEquals(1, queries.search(obj("year", 2099, "school", "东南大学", "schoolExact", true)).path("total").asInt());
    assertEquals(3, queries.search(obj("year", 2099, "school", "大学")).path("total").asInt());
    assertEquals(2, queries.search(obj("year", 2099, "school", "东南")).path("total").asInt());
    assertEquals(0, queries.search(obj("year", 2099, "school", "北京大学")).path("total").asInt());
    var page = queries.search(obj("year", 2099, "school", "东南大学", "pageSize", 1));
    assertEquals(2, page.path("total").asInt());
    assertEquals(1, page.path("items").size());
    page.path("items").forEach(row -> assertTrue(row.path("schoolName").asText().contains("东南大学")));

    var options = queries.options(obj("year", 2099));
    var schools = options.path("schools");
    assertEquals(3, schools.size(), schools.toString());
    assertTrue(schools.toString().contains("南京大学"), schools.toString());
  }

  /**
   * 验证真实目录查询在数据库筛选分页，避免全量负载扫描。
   */
  @Test
  void actualCatalogQueryAvoidsFullPayloadScan() { // 验证真实目录查询在数据库筛选分页，避免全量负载扫描。
    for (int year : new int[]{2027, 2026}) {
      long start = System.nanoTime();
      var result = assertTimeout(Duration.ofSeconds(5), () ->
          queries.search(obj("year", year, "major", "计算机技术", "score", 340)));
      System.out.printf("院校查询验证 year=%d total=%d items=%d elapsedMs=%.1f%n", year,
          result.path("total").asLong(), result.path("items").size(),
          (System.nanoTime() - start) / 1_000_000.0);
      assertTrue(result.path("items").size() <= 20);
      result.path("items").forEach(row -> {
        assertEquals(year, row.path("year").asInt());
        assertTrue(row.path("major").asText().contains("计算机技术"));
        assertTrue(row.path("scoreLine").isNull() || row.path("scoreLine").asDouble() <= 340);
      });
    }
    var plan = jdbc.queryForList("EXPLAIN SELECT payload FROM programs WHERE owner_id='public' "
        + "AND catalog_year=2027 ORDER BY created_at,id LIMIT 20");
    assertEquals("ix_programs_public_year_page", plan.get(0).get("key"));
    var absent = assertTimeout(Duration.ofSeconds(5), () ->
        queries.search(obj("year", 2026, "major", "不存在的专业-" + UUID.randomUUID(), "score", 340)));
    assertEquals(0, absent.path("total").asInt());
    assertTrue(absent.path("items").isEmpty());
  }
}
