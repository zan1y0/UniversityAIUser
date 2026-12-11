/**
 * 文件说明：掌握度模型输入输出、历史窗口、推荐降级和 HTTP 异常处理的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.ai;

import static com.kaoyan.ai.common.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.persistence.repository.PredictionResultRepository;
import com.kaoyan.ai.service.analytics.KnowledgeTracingService;
import com.kaoyan.ai.service.analytics.TrainingSequenceService;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * 掌握度模型输入输出、历史窗口、推荐降级和 HTTP 异常处理的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code CatalogService catalog}；{@code TrainingSequenceService sequence}；{@code MasteryPredictor predictor}。</p>
 */
class MasteryContractTests {
  final String subject = id(), knowledge = id(), unseen = id(), question = id(), version = id();
  final CatalogService catalog = mock(CatalogService.class);
  final TrainingSequenceService sequence = mock(TrainingSequenceService.class);
  final MasteryPredictor predictor = mock(MasteryPredictor.class);

  @Test
  void blendSourceAndWeightSurviveApiAndLegacyAdaptation() {
    var service = service();
    var response = output();
    ((ObjectNode) response.path("knowledgeMastery").path(0))
        .put("source", "blend").put("weight", 0.63).put("confidence", 0.8);
    when(predictor.predict(any())).thenReturn(Optional.of(response));
    var estimate = execute(service, "op139").path("items").path(0);
    assertEquals("blend", estimate.path("source").asText());
    assertEquals(0.63, estimate.path("weight").asDouble());
    assertEquals(0.35, estimate.path("mastery").asDouble());
    assertEquals("kt-gkt-v1", estimate.path("modelVersion").asText());
    assertEquals("kt-greedy-v1", execute(service, "op140").path("algorithmVersion").asText());
    var legacy = obj("items", arr(obj("knowledgeId", knowledge, "mastery", 0.0)));
    service.applyLegacy("student", subject, LocalDate.now(ZONE).minusDays(1), LocalDate.now(ZONE), "op073", legacy);
    assertEquals(0.35, legacy.path("items").path(0).path("mastery").asDouble());

    service = service();
    response.set("recommendedQuestions", arr(obj("questionId", question, "rank", 1, "source", "blend")));
    when(predictor.predict(any())).thenReturn(Optional.of(response));
    var recommendation = execute(service, "op140").path("items").path(0);
    assertEquals("blend", recommendation.path("source").asText());
    assertEquals(0.63, recommendation.path("weight").asDouble());
  }

  /**
   * 构造测试业务记录或训练行，明确输入字段和边界值。
   *
   * @param correct 本次作答是否正确
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  ObjectNode row(boolean correct) {
    return obj("correct", correct, "knowledgeId", knowledge, "source", "practice",
        "questionVersionId", version, "createdAt", Instant.now().minusSeconds(60).toString());
  }

  /**
   * 构造测试模型响应，控制版本、预测值及推荐内容。
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  ObjectNode output() {
    return obj("modelVersion", "kt-gkt-v1", "knowledgeMastery", arr(
        obj("knowledgeId", knowledge, "mastery", 0.35, "source", "model"),
        obj("knowledgeId", unseen, "mastery", 0.9, "source", "model")), "recommendedQuestions", arr());
  }

  /**
   * 装配测试知识追踪服务与模拟依赖。
   *
   * @return 处理得到的 {@code KnowledgeTracingService} 对象，供调用链后续步骤使用
   */
  KnowledgeTracingService service() {
    var tree = obj("nodes", arr(obj("id", knowledge), obj("id", unseen)));
    when(catalog.subject(subject)).thenReturn(tree);
    when(catalog.learningNodes(tree)).thenReturn(List.of(obj("id", knowledge), obj("id", unseen)));
    when(catalog.questions(subject, null, null)).thenReturn(
        List.of(obj("id", question, "versionId", version, "knowledgeId", knowledge)));
    when(predictor.version()).thenReturn("kt-gkt-v1");
    when(predictor.predict(any())).thenReturn(Optional.of(output()));
    when(sequence.sequence(anyString(), eq(subject), any(Instant.class))).thenReturn(List.of(row(false)));
    return new KnowledgeTracingService(catalog, sequence, predictor, new RuleMasteryPredictor(),
        mock(PredictionResultRepository.class));
  }

  /**
   * 执行待测试的业务操作并返回结果用于断言。
   *
   * @param service 当前测试装配的业务服务
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  JsonNode execute(KnowledgeTracingService service, String op) {
    return service.execute(op, new DomainContext("student", Map.of(), obj("subjectId", subject), obj()));
  }

  /**
   * 验证仅使用规定的最近历史窗口，作答证据变化使预测缓存失效。
   */
  @Test
  void latest100HistoryAndAttemptChangesInvalidateCache() {
    var service = service();
    List<ObjectNode> rows = new ArrayList<>();
    for (int i = 0; i < 110; i++) rows.add(row(false).put("attemptNo", i + 1));
    when(sequence.sequence(anyString(), eq(subject), any(Instant.class))).thenReturn(rows);
    var result = execute(service, "op139");
    assertTrue(result.path("items").path(1).path("mastery").isNull());
    assertEquals(100, result.path("items").path(0).path("sampleCount").asInt());
    execute(service, "op140");
    verify(predictor).predict(argThat(request -> request.path("history").size() == 100
        && request.path("history").path(0).path("attemptNo").asInt() == 11
        && question.equals(request.path("history").path(0).path("questionId").asText())));
    rows.add(row(true));
    execute(service, "op139");
    verify(predictor, times(2)).predict(any());
  }

  /**
   * 验证有效估计参与推荐，无效数值和未知题目触发规则处理。
   */
  @Test
  void validEstimatesUseGreedyButInvalidValuesAndUnknownQuestionsUseRule() {
    var service = service();
    assertEquals("kt-greedy-v1", execute(service, "op140").path("algorithmVersion").asText());
    service = service();
    var bad = output();
    ((ObjectNode) bad.path("knowledgeMastery").path(0)).put("mastery", 1.2);
    bad.set("recommendedQuestions", arr(obj("questionId", id(), "rank", 1)));
    when(predictor.predict(any())).thenReturn(Optional.of(bad));
    var result = execute(service, "op139");
    assertEquals(RuleMasteryPredictor.VERSION, result.path("algorithmVersion").asText());
    assertTrue(result.path("items").path(0).path("confidence").isNull());
    assertEquals("rule", execute(service, "op140").path("items").path(0).path("source").asText());
  }

  /**
   * 验证知识追踪增强不改变原统计字段及日期窗口语义。
   */
  @Test
  void legacyFieldsAndDateWindowArePreserved() {
    var service = service();
    var yesterday = LocalDate.now(ZONE).minusDays(1);
    var within = row(false).put("createdAt", yesterday.atTime(12, 0).atZone(ZONE).toInstant().toString());
    var old = row(true).put("createdAt", yesterday.minusDays(3).atStartOfDay(ZONE).toInstant().toString());
    when(sequence.sequence(anyString(), eq(subject), any(Instant.class)))
        .thenReturn(List.of(old, within, within.deepCopy().put("source", "exam")));
    var legacy = obj("items", arr(obj("knowledgeId", knowledge, "attemptCount", 1,
        "correctCount", 0, "mastery", 0.0), obj("knowledgeId", unseen,
        "attemptCount", 0, "correctCount", 0, "mastery", null)));
    service.applyLegacy("student", subject, yesterday, yesterday, "op049", legacy);
    assertEquals(0.35, legacy.path("items").path(0).path("mastery").asDouble());
    assertTrue(legacy.path("items").path(1).path("mastery").isNull());
    assertEquals(4, legacy.path("items").path(0).size());
    verify(predictor).predict(argThat(request -> request.path("history").size() == 1));
  }

  /**
   * 验证无效 JSON、版本或模型约束错误按不可用处理且不无效重试。
   */
  @Test
  void malformedJsonVersionAndValidationErrorsAreUnavailableWithoutRetry() {
    for (int scenario = 0; scenario < 3; scenario++) {
      var builder = RestClient.builder().baseUrl("http://model.test");
      var server = MockRestServiceServer.bindTo(builder).build();
      var response = server.expect(requestTo("http://model.test/v1/mastery"));
      if (scenario == 0) response.andRespond(withSuccess("{bad-json", MediaType.APPLICATION_JSON));
      if (scenario == 1) response.andRespond(withSuccess(output().put("modelVersion", "unexpected").toString(), MediaType.APPLICATION_JSON));
      if (scenario == 2) response.andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY));
      var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true, "kt-gkt-v1", "", builder.build());
      assertTrue(http.predict(obj()).isEmpty());
      server.verify();
    }
  }

  /**
   * 验证真实 HTTP 读取超时不会越过降级边界中断业务。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  void realHttpReadTimeoutDoesNotEscape() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/mastery", exchange -> {
      try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
      exchange.close();
    });
    server.start();
    try {
      var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true,
          "http://127.0.0.1:" + server.getAddress().getPort(), 100, "kt-gkt-v1", "");
      long start = System.nanoTime();
      assertTrue(http.predict(obj()).isEmpty());
      assertTrue((System.nanoTime() - start) / 1_000_000 < 1500);
    } finally { server.stop(0); }
  }

  /**
   * 验证规则降级利用有效证据，对未见知识点保留未知掌握度。
   */
  @Test
  void ruleFallbackUsesAllEvidenceAndKeepsUnseenMasteryNull() {
    var service = service();
    when(predictor.predict(any())).thenReturn(Optional.empty());
    List<ObjectNode> rows = new ArrayList<>();
    for (int i = 0; i < 150; i++) rows.add(row(i < 50));
    when(sequence.sequence(anyString(), eq(subject), any(Instant.class))).thenReturn(rows);
    var result = execute(service, "op139");
    assertEquals(1.0 / 3, result.path("items").path(0).path("mastery").asDouble());
    assertEquals(150, result.path("items").path(0).path("sampleCount").asInt());
    assertTrue(result.path("items").path(1).path("mastery").isNull());
  }

  /**
   * 验证知识点名称与题干直接取自知识树和题库的 payload，缺字段时留空交给前端回退。
   */
  @Test
  void knowledgeNamesAndQuestionStemsComeFromCatalogPayload() {
    var service = service();
    when(catalog.learningNodes(any())).thenReturn(List.of(
        obj("id", knowledge, "name", "顺序表"), obj("id", unseen, "name", "线性表")));
    when(catalog.questions(subject, null, null)).thenReturn(List.of(
        obj("id", question, "versionId", version, "knowledgeId", knowledge,
            "stem", "This is the small town ______ we first met."),
        obj("id", id(), "versionId", id(), "knowledgeId", unseen)));
    var mastery = execute(service, "op139");
    assertEquals("顺序表", mastery.path("items").path(0).path("knowledgeName").asText());
    assertEquals("线性表", mastery.path("items").path(1).path("knowledgeName").asText());
    when(predictor.predict(any())).thenReturn(Optional.of(output().set("recommendedQuestions",
        arr(obj("questionId", question, "rank", 1)))));
    var recommendation = execute(service, "op140").path("items").path(0);
    assertEquals("顺序表", recommendation.path("knowledgeName").asText());
    assertEquals("This is the small town ______ we first met.",
        recommendation.path("questionStem").asText());
    var noName = service();
    assertEquals("", execute(noName, "op139").path("items").path(0).path("knowledgeName").asText());
  }

  /**
   * 验证规则预测与统计口径一致，忽略非法作答标签。
   */
  @Test
  void rulePredictorSharesStatisticalDefinitionAndRejectsInvalidLabels() {
    var result = new RuleMasteryPredictor().predict(obj("history", arr(
        obj("knowledgeId", knowledge, "correct", 1), obj("knowledgeId", knowledge, "correct", 0),
        obj("knowledgeId", knowledge, "correct", 7)), "candidates", arr(knowledge, unseen))).orElseThrow();
    Map<String, JsonNode> estimates = new HashMap<>();
    result.path("knowledgeMastery").forEach(item -> estimates.put(item.path("knowledgeId").asText(), item));
    assertEquals(0.5, estimates.get(knowledge).path("mastery").asDouble());
    assertEquals(2, estimates.get(knowledge).path("sampleCount").asInt());
    assertTrue(estimates.get(unseen).path("mastery").isNull());
  }
}
