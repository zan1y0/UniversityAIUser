/**
 * 文件说明：在线反馈旁路的测试，覆盖奖励口径、幂等投递以及模型服务不可用时不阻塞主提交。
 */
package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.infrastructure.ai.RuleMasteryPredictor;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * 在线反馈旁路的测试，覆盖奖励口径、幂等投递以及模型服务不可用时不阻塞主提交。
 * <p>测试范围：奖励口径直接断言静态方法；投递行为用本地 HTTP 替身观察真实请求。</p>
 */
class BanditFeedbackTests {
  final String knowledge = "knowledge-1";

  /**
   * 奖励主口径是掌握度增量，拿不到增量时退化为期望增益近似。
   */
  @Test
  void rewardFollowsMasteryDeltaThenExpectedGain() {
    assertEquals(0.015, BanditFeedbackService.reward(0.0, 0.5, true), 1e-9);
    assertEquals(0.0, BanditFeedbackService.reward(0.5, 0.25, false), 1e-9);
    double gain = 0.03 * BanditFeedbackService.PRIOR * (1 - BanditFeedbackService.PRIOR);
    assertEquals(gain, BanditFeedbackService.reward(null, BanditFeedbackService.PRIOR, true), 1e-6);
    assertEquals(BanditFeedbackService.reward(null, BanditFeedbackService.PRIOR, false),
        gain * BanditFeedbackService.ERROR_FACTOR, 1e-6);
  }

  /**
   * 同一用户同一知识点同一作答序号只发送一次，且请求体带上 0 到 1 的奖励与 recommended 标记。
   *
   * @throws Exception 本地 HTTP 服务启动或等待失败时抛出
   */
  @Test
  void feedbackIsDeliveredOncePerAttempt() throws Exception {
    List<String> bodies = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch latch = new CountDownLatch(1);
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/bandit/feedback", exchange -> {
      bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      byte[] out = obj("ok", true, "pulls", 1, "persisted", false).toString()
          .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, out.length);
      exchange.getResponseBody().write(out);
      exchange.close();
      latch.countDown();
    });
    server.start();
    var training = mock(TrainingSequenceService.class);
    when(training.sequence(anyString(), anyString(), any(Instant.class)))
        .thenReturn(List.of(row("a1", false), row("a2", true)));
    var service = new BanditFeedbackService(training, new RuleMasteryPredictor(), true,
        RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build());
    try {
      long start = System.nanoTime();
      service.reportAsync("student", "subject", knowledge, "a2", 2, true);
      // 入队立即返回，HTTP 调用发生在后台线程。
      assertTrue((System.nanoTime() - start) / 1_000_000 < 50);
      assertTrue(latch.await(2, TimeUnit.SECONDS));
      JsonNode body = parse(bodies.get(0));
      assertEquals("student", body.path("userId").asText());
      assertEquals(knowledge, body.path("knowledgeId").asText());
      assertEquals(1, body.path("recommended").asInt());
      // 作答前 0/1=0，作答后 1/2=0.5，增量 0.5 按 0.03 缩放到训练时的奖励量级。
      assertEquals(0.015, body.path("reward").asDouble(), 1e-6);
      service.reportAsync("student", "subject", knowledge, "a2", 2, true);
      Thread.sleep(300);
      assertEquals(1, bodies.size());
    } finally {
      service.shutdown();
      server.stop(0);
    }
  }

  /**
   * 模型服务不可达时反馈只记日志，不抛异常也不拖慢调用方；开关关闭时完全不投递。
   */
  @Test
  void unavailableProviderNeverThrowsOrBlocksSubmit() {
    var dead = new BanditFeedbackService(mock(TrainingSequenceService.class), new RuleMasteryPredictor(),
        true, RestClient.builder().baseUrl("http://127.0.0.1:1").build());
    try {
      long start = System.nanoTime();
      assertDoesNotThrow(() -> dead.reportAsync("student", "subject", knowledge, "a1", 1, true));
      assertTrue((System.nanoTime() - start) / 1_000_000 < 50);
    } finally {
      dead.shutdown();
    }
    var disabled = new BanditFeedbackService(mock(TrainingSequenceService.class),
        new RuleMasteryPredictor(), false, RestClient.builder().baseUrl("http://127.0.0.1:1").build());
    assertDoesNotThrow(() -> disabled.reportAsync("student", "subject", knowledge, "a1", 1, true));
    disabled.shutdown();
  }

  /**
   * 构造一条训练行，用于掌握度增量计算。
   *
   * @param eventId 作答记录 ID
   * @param correct 本次作答是否正确
   * @return 规范化训练行
   */
  ObjectNode row(String eventId, boolean correct) {
    return obj("eventId", eventId, "knowledgeId", knowledge, "correct", correct,
        "createdAt", Instant.now().toString());
  }
}
