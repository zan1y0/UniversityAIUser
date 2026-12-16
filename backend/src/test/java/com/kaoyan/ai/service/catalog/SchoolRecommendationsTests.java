/**
 * 文件说明：择校推荐筛选、历史证据、风险解释和分数更新的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * 择校推荐筛选、历史证据、风险解释和分数更新的测试，验证正常流程、关键边界及回归行为。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code List<ObjectNode> rows}；{@code Map<String, JsonNode> originals}。</p>
 */
class SchoolRecommendationsTests {
  private final List<ObjectNode> rows = new ArrayList<>();
  private final Map<String, JsonNode> originals = new HashMap<>();
  /**
   * 构造择校推荐或模型推理的测试输入条件。
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode input() { // 构造择校推荐或模型推理的测试输入条件。
     return obj("undergraduateMajor", "计算机技术", "year", 2026,
      "estimatedScore", 350, "difficulty", "medium"); }
  /**
   * 构造测试业务记录或训练行，明确输入字段和边界值。
   *
   * @param school 院校名称或标识
   * @param year 目录或历史证据所属年份
   * @param score 学生作业或考试成绩
   * @param mode 学习模式或处理模式
   * @param math 用户数学考试要求
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode row(String school, int year, Double score, String mode, String math) { // 构造测试业务记录或训练行，明确输入字段和边界值。
    String id = UUID.randomUUID().toString();
    ObjectNode row = obj("id", id, "schoolName", school, "programName", "085404 计算机技术 · 001 计算机学院",
        "major", "计算机技术", "region", "江苏", "year", year, "difficulty", "medium", "scoreLine", score,
        "enrollment", 20, "admissionRatio", null, "sources", arr(obj("title", "测试公告", "url", "https://example.test/notice")), "snapshotId", id);
    rows.add(row);
    originals.put(id, obj("majorCode", "085404", "departmentCode", "001", "department", "计算机学院",
        "studyMode", mode, "examMode", "统考", "examSubjects", "101 政治 | 204 英语（二） | " + math + " | 408 计算机综合",
        "enrollmentExam", year == 2026 ? 20 : 30, "enrollmentBasis", "不含推免"));
    return row;
  }

  /**
   * 验证历史中位数相同时参考稳定性，并给出有证据的风险解释。
   */
  @Test void equalMedianUsesHistoryStabilityAndExplainsActualRisks() { // 验证历史中位数相同时参考稳定性，并给出有证据的风险解释。
    row("稳定院校", 2024, 338.0, "全日制", "302 数学（二）");
    row("稳定院校", 2025, 342.0, "全日制", "302 数学（二）");
    row("稳定院校", 2026, null, "全日制", "302 数学（二）");
    row("波动院校", 2024, 315.0, "全日制", "302 数学（二）");
    row("波动院校", 2025, 365.0, "全日制", "302 数学（二）");
    row("波动院校", 2026, null, "全日制", "302 数学（二）");
    var result = SchoolRecommendations.recommend(input(), rows, originals).path("items");
    assertEquals("稳定院校", result.get(0).path("program").path("schoolName").asText());
    assertEquals(340, result.get(0).path("referenceScore").asDouble());
    assertTrue(result.get(0).path("matchScore").asDouble() > result.get(1).path("matchScore").asDouble());
    assertEquals(50, result.get(1).path("scoreVolatility").asDouble());
    assertTrue(result.get(1).path("risks").toString().contains("波动 50 分"));
    assertEquals(-10, result.get(0).path("enrollmentChange").asInt());
    assertFalse(result.get(0).has("probability"));
  }

  /**
   * 验证仅按已知数学及学习形式筛选，并排除特殊考试类型。
   */
  @Test void filtersOnlyKnownMathAndStudyModeAndExcludesSpecialExams() { // 验证仅按已知数学及学习形式筛选，并排除特殊考试类型。
    var valid = row("全日制数二", 2026, 330.0, "全日制", "302 数学（二）");
    row("非全日制数二", 2026, 330.0, "非全日制", "302 数学（二）");
    row("全日制数一", 2026, 330.0, "全日制", "301 数学（一）");
    var special = row("推免", 2026, 330.0, "全日制", "302 数学（二）");
    ((ObjectNode) originals.get(special.path("id").asText())).put("examMode", "推免");
    var missing = row("未知科目", 2026, 330.0, "全日制", "302");
    ((ObjectNode) originals.get(missing.path("id").asText())).remove("examSubjects");
    var input = input().put("studyMode", "全日制").put("mathExam", "math2");
    var result = SchoolRecommendations.recommend(input, rows, originals);
    assertEquals(1, result.path("total").asInt());
    assertEquals(valid.path("id"), result.path("items").get(0).path("program").path("id"));
  }

  /**
   * 验证缺失数据保持未知，分页不丢失候选专业。
   */
  @Test void missingDataStaysUnknownAndPaginationPreservesAllCandidates() { // 验证缺失数据保持未知，分页不丢失候选专业。
    for (int i = 0; i < 23; i++) row("缺线院校"+i, 2026, null, "全日制", "302 数学（二）");
    var result = SchoolRecommendations.recommend(input().put("page", 3).put("pageSize", 10), rows, originals);
    assertEquals(23, result.path("total").asInt());
    assertEquals(3, result.path("items").size());
    var item = result.path("items").get(0);
    assertTrue(item.path("matchScore").isNull());
    assertTrue(item.path("referenceScore").isNull());
    assertEquals("pending", item.path("tier").asText());
    assertTrue(item.path("missingFields").toString().contains("scoreLine"));
  }

  /**
   * 验证口径不兼容的历史和未知年份不作为虚假参考。
   */
  @Test void incompatibleHistoryAndUnknownYearNeverSupplyFalseReference() { // 验证口径不兼容的历史和未知年份不作为虚假参考。
    row("同校", 2025, 350.0, "非全日制", "302 数学（二）");
    row("同校", 2024, 340.0, "全日制", "301 数学（一）");
    var current = row("同校", 2026, null, "全日制", "302 数学（二）");
    var item = SchoolRecommendations.analyze(input(), current, rows, originals);
    assertTrue(item.path("scoreHistory").isEmpty());
    assertTrue(item.path("referenceScore").isNull());
    assertEquals(0, SchoolRecommendations.recommend(input().put("year", 2027), rows, originals).path("total").asInt());
  }

  /**
   * 验证修改分数会重新计算风险，并尊重 300 分等总分口径。
   */
  @Test void scoreUpdatesRecomputeRiskAndRespect300PointScale() { // 验证修改分数会重新计算风险，并尊重 300 分等总分口径。
    var current = row("普通专业", 2026, 340.0, "全日制", "302 数学（二）");
    assertEquals("highRisk", SchoolRecommendations.analyze(input().put("estimatedScore", 320), current, rows, originals).path("tier").asText());
    assertEquals("safety", SchoolRecommendations.analyze(input().put("estimatedScore", 370), current, rows, originals).path("tier").asText());
    assertThrows(com.kaoyan.ai.common.exception.ApiException.class, () -> SchoolRecommendations.recommend(input().put("scoreScale", 300), rows, originals));
  }
}
