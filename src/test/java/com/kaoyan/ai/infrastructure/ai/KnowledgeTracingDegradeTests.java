/**
 * 文件说明：知识追踪降级路径的测试，覆盖版本不匹配、未启用、空历史、未知知识点、超时、空掌握度和缓存命中。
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
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * 知识追踪降级路径的测试，覆盖版本不匹配、未启用、空历史、未知知识点、超时、空掌握度和缓存命中。
 * <p>测试范围：用可控的模型替身或模拟预测器驱动真实业务服务，断言降级来源、算法版本和降级原因。</p>
 */
class KnowledgeTracingDegradeTests {
  final String subject = id();
  final String knowledge = id();
  final String unknown = id();
  final String question = id();
  final String version = id();
  final String user = "student";

  /**
   * 构造只包含一个知识点和一道题的目录替身。
   *
   * @param catalog 公共目录服务替身
   */
  void stubCatalog(CatalogService catalog) {
    var tree = obj("nodes", arr(obj("id", knowledge)));
    when(catalog.subject(subject)).thenReturn(tree);
    when(catalog.learningNodes(tree)).thenReturn(List.of(obj("id", knowledge)));
    when(catalog.questions(subject, null, null)).thenReturn(
        List.of(obj("id", question, "versionId", version, "knowledgeId", knowledge)));
  }

  /**
   * 构造一条答错的历史作答行。
   *
   * @return 规范化训练行
   */
  ObjectNode wrongRow() {
    return obj("correct", false, "knowledgeId", knowledge, "source", "practice",
        "questionVersionId", version, "createdAt", Instant.now().minusSeconds(60).toString());
  }

  /**
   * 装配知识追踪服务，目录与训练序列固定，预测器由参数注入。
   *
   * @param predictor 掌握度预测器
   * @param rows 训练序列行
   * @return 待测试的业务服务
   */
  KnowledgeTracingService service(MasteryPredictor predictor, List<ObjectNode> rows) {
    var catalog = mock(CatalogService.class);
    stubCatalog(catalog);
    var sequence = mock(TrainingSequenceService.class);
    when(sequence.sequence(anyString(), eq(subject), any(Instant.class))).thenReturn(rows);
    return new KnowledgeTracingService(catalog, sequence, predictor, new RuleMasteryPredictor(),
        mock(PredictionResultRepository.class));
  }

  /**
   * 把 HTTP 适配器包装成生产环境使用的降级链。
   *
   * @param http 外部模型客户端
   * @return 模型优先、规则兜底的预测器
   */
  MasteryPredictor chain(HttpMasteryPredictor http) {
    return new FallbackMasteryPredictor(http, new RuleMasteryPredictor());
  }

  /**
   * 执行 op139 并返回响应。
   *
   * @param service 待测试的业务服务
   * @return 掌握度响应
   */
  JsonNode mastery(KnowledgeTracingService service) {
    return service.execute("op139", new DomainContext(user, Map.of(), obj("subjectId", subject), obj()));
  }

  /**
   * 版本不一致时必须降级到规则口径，并把原因标识为版本不匹配。
   */
  @Test
  void versionMismatchFallsBackAndReportsReason() {
    var builder = RestClient.builder().baseUrl("http://model.test");
    var server = MockRestServiceServer.bindTo(builder).build();
    server.expect(requestTo("http://model.test/v1/mastery")).andRespond(withSuccess(
        obj("modelVersion", "kt-gkt-v1", "knowledgeMastery", arr(obj("knowledgeId", knowledge,
            "mastery", 0.9, "sampleCount", 1, "source", "model")),
            "recommendedQuestions", arr()).toString(), MediaType.APPLICATION_JSON));
    var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true, "kt-dkt-noid-v1", "",
        builder.build());
    var result = mastery(service(chain(http), List.of(wrongRow())));
    server.verify();
    assertEquals("rule", result.path("items").path(0).path("source").asText());
    assertEquals(0.0, result.path("items").path(0).path("mastery").asDouble());
    assertEquals(RuleMasteryPredictor.VERSION, result.path("algorithmVersion").asText());
    assertEquals(HttpMasteryPredictor.REASON_VERSION_MISMATCH, http.lastFallbackReason());
  }

  /**
   * 模型开关关闭时不发起任何调用，响应保持规则口径。
   */
  @Test
  void disabledModelKeepsRuleSourceWithoutCallingProvider() {
    var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), false, "kt-dkt-noid-v1", "",
        (RestClient) null);
    var result = mastery(service(chain(http), List.of(wrongRow())));
    assertEquals("rule", result.path("items").path(0).path("source").asText());
    assertEquals(RuleMasteryPredictor.VERSION, result.path("algorithmVersion").asText());
    assertEquals(HttpMasteryPredictor.REASON_DISABLED, http.lastFallbackReason());
  }

  /**
   * 没有任何作答证据时必须返回空掌握度，不能把模型的冷启动值当成已有证据。
   */
  @Test
  void emptyHistoryAndColdStartValuesStayNull() {
    var builder = RestClient.builder().baseUrl("http://model.test");
    var server = MockRestServiceServer.bindTo(builder).build();
    server.expect(requestTo("http://model.test/v1/mastery")).andRespond(withSuccess(
        obj("modelVersion", "kt-dkt-noid-v1", "knowledgeMastery", arr(obj("knowledgeId", knowledge,
            "mastery", 0.9, "sampleCount", 0, "source", "model")),
            "recommendedQuestions", arr()).toString(), MediaType.APPLICATION_JSON));
    var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true, "kt-dkt-noid-v1", "",
        builder.build());
    var result = mastery(service(chain(http), List.of()));
    var item = result.path("items").path(0);
    assertTrue(item.path("mastery").isNull());
    assertEquals(0, item.path("sampleCount").asInt());
    assertEquals("rule", item.path("source").asText());
    assertEquals(RuleMasteryPredictor.VERSION, result.path("algorithmVersion").asText());
  }

  /**
   * 模型返回的知识点不在本科目知识树里时不得进入响应。
   */
  @Test
  void unknownKnowledgeFromModelIsIgnored() {
    var builder = RestClient.builder().baseUrl("http://model.test");
    var server = MockRestServiceServer.bindTo(builder).build();
    server.expect(requestTo("http://model.test/v1/mastery")).andRespond(withSuccess(
        obj("modelVersion", "kt-dkt-noid-v1", "knowledgeMastery", arr(obj("knowledgeId", unknown,
            "mastery", 0.88, "sampleCount", 5, "source", "model")),
            "recommendedQuestions", arr()).toString(), MediaType.APPLICATION_JSON));
    var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true, "kt-dkt-noid-v1", "",
        builder.build());
    var result = mastery(service(chain(http), List.of(wrongRow())));
    assertEquals(1, result.path("items").size());
    assertEquals(knowledge, result.path("items").path(0).path("knowledgeId").asText());
    assertEquals("rule", result.path("items").path(0).path("source").asText());
  }

  /**
   * 读取超时必须被降级吸收，并把原因标识为超时。
   *
   * @throws Exception 本地 HTTP 服务启动失败时抛出
   */
  @Test
  void readTimeoutDegradesWithTimeoutReason() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/mastery", exchange -> {
      try {
        Thread.sleep(500);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      exchange.close();
    });
    server.start();
    try {
      var http = new HttpMasteryPredictor(mock(JdbcTemplate.class), true,
          "http://127.0.0.1:" + server.getAddress().getPort(), 100, "kt-dkt-noid-v1", "");
      long start = System.nanoTime();
      var result = mastery(service(chain(http), List.of(wrongRow())));
      assertTrue((System.nanoTime() - start) / 1_000_000 < 1500);
      assertEquals("rule", result.path("items").path(0).path("source").asText());
      assertEquals(HttpMasteryPredictor.REASON_TIMEOUT, http.lastFallbackReason());
    } finally {
      server.stop(0);
    }
  }

  /**
   * 相同输入第二次读取时必须命中缓存，不重复请求模型。
   */
  @Test
  void identicalInputHitsLocalCache() {
    var predictor = mock(MasteryPredictor.class);
    when(predictor.enabled()).thenReturn(true);
    when(predictor.version()).thenReturn("kt-dkt-noid-v1");
    when(predictor.predict(any())).thenReturn(Optional.of(obj("modelVersion", "kt-dkt-noid-v1",
        "knowledgeMastery", arr(obj("knowledgeId", knowledge, "mastery", 0.5, "sampleCount", 1,
            "source", "model")), "recommendedQuestions", arr())));
    var service = service(predictor, List.of(wrongRow()));
    var first = mastery(service);
    var second = mastery(service);
    verify(predictor, times(1)).predict(any());
    assertEquals(first.path("asOf").asText(), second.path("asOf").asText());
    assertEquals("model", second.path("items").path(0).path("source").asText());
  }
}
