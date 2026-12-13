/**
 * 文件说明：后台异步任务与模型调用结果的完整业务流程的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.Jsons.*;
import static com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.api.contract.ContractRegistry;
import com.kaoyan.ai.common.*;
import com.kaoyan.ai.infrastructure.ai.ModelGateway;
import com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;

/**
 * 测试专用模型替身，验证成功分支与取消竞争；运行时绝不启用。
 * 后台异步任务与模型调用结果的完整业务流程的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code MockMvc mvc}；{@code TestProvider provider}；{@code RecordRepository db}；{@code MockHttpSession session}。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:provider-flows;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.local-student-password=LocalStudy2026!",
      "app.seed-local=true"
    })
@AutoConfigureMockMvc
@Import(BackendModelFlowTests.ProviderConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BackendModelFlowTests {
  /**
   * 测试模型依赖配置，向测试上下文注册替代真实服务的模型实现。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  @TestConfiguration
  static class ProviderConfiguration {
    /**
     * 创建测试专用模型 Bean，替代真实外部模型服务。
     *
     * @param contract OpenAPI 契约注册及校验组件
     * @return 处理得到的 {@code TestProvider} 对象，供调用链后续步骤使用
     */
    @Bean
    @Primary
    TestProvider provider(ContractRegistry contract) { // 创建测试专用模型 Bean，替代真实外部模型服务。
      return new TestProvider(contract);
    }
  }

  /**
   * 可控制输出和失败时机的测试模型，实现异步任务成功、失败及取消场景。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  static class TestProvider extends ModelGateway {
    volatile boolean failScore = false;
    volatile CountDownLatch gate = new CountDownLatch(0), started = new CountDownLatch(0);
    volatile String lastAvatarPrompt;

    /**
     * 构造测试专用对象并注入当前用例所需的模拟依赖或客户端状态。
     *
     * @param c 领域请求上下文，包含用户及请求参数
     */
    TestProvider(ContractRegistry c) { // 初始化TestProvider，保存依赖或初始数据。
      super("", "", "", "", "", 1, c);
    }

    /**
     * 返回测试模型版本标识，供结果版本断言使用。
     *
     * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
     */
    @Override
    public String version() { // 返回测试模型版本标识，供结果版本断言使用。
      return "test-provider";
    }

    /**
     * 生成符合当前测试模型约束的模拟输出，驱动成功或失败分支。
     *
     * @param schema 当前业务使用的 Schema 名称或模型约束文本
     * @param prompt 提交给模型的业务提示词
     * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
     */
    @Override
    public JsonNode withSchema(String schema, String prompt) { // 生成符合当前测试模型约束的模拟输出，驱动成功或失败分支。
      if (schema.equals("ScoreDimension")) {
        if (failScore) throw new ApiException(503, "DEPENDENCY_UNAVAILABLE", "测试评分服务不可用");
        return obj("name", "主观题", "score", 8, "maxScore", 10, "feedback", "概念清晰，补充条件分析。");
      }
      if (schema.equals("AvatarInteraction")) {
        lastAvatarPrompt = prompt;
        return obj(
            "kind",
            "avatarInteraction",
            "text",
            "我在，先深呼吸，再学十分钟。",
            "transcript",
            null,
            "audioFileId",
            null,
            "actionCode",
            "encourage",
            "sources",
            arr(),
            "modelVersion",
            "test-provider");
      }
      if (schema.equals("QaGuidance")) {
        started.countDown();
        try {
          if (!gate.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("测试门闩超时");
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
        return obj(
            "steps",
            arr("先观察函数变化率。"),
            "hints",
            arr("对比割线与切线。"),
            "method",
            "通过极限理解导数",
            "sources",
            arr(),
            "modelVersion",
            "test-provider");
      }
      throw new IllegalArgumentException(schema);
    }
  }

  @Autowired MockMvc mvc;
  @Autowired TestProvider provider;
  @Autowired RecordRepository db;
  MockHttpSession session;
  String csrf;

  /**
   * 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
   *
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param data 当前流程的业务数据
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode call(String method, String path, JsonNode data, String key, int status)
      throws Exception { // 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
    var b = request(HttpMethod.valueOf(method), java.net.URI.create("/api/v1" + path));
    if (session != null) b.session(session);
    if (csrf != null) b.header("X-CSRF-Token", csrf);
    if (key != null) b.header("Idempotency-Key", key);
    if (data != null) b.contentType(MediaType.APPLICATION_JSON).content(data.toString());
    MvcResult r = mvc.perform(b).andReturn();
    session = (MockHttpSession) r.getRequest().getSession(false);
    assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString());
    return parse(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
        .get("data");
  }

  /**
   * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @BeforeEach
  void login() throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
    csrf = call("GET", "/session/csrf", null, null, 200).path("token").asText();
    call(
        "POST",
        "/session/login",
        obj("email", "student@example.test", "password", "LocalStudy2026!"),
        null,
        200);
    csrf = call("GET", "/session/csrf", null, null, 200).path("token").asText();
    provider.failScore = false;
    provider.gate = new CountDownLatch(0);
    provider.started = new CountDownLatch(0);
  }

  /**
   * 提交带认证和 JSON 正文的测试 POST 请求。
   *
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode post(String path, JsonNode body, int status) throws Exception { // 提交带认证和 JSON 正文的测试 POST 请求。
    String key = body.has("requestId") ? body.path("requestId").asText() : id();
    return call("POST", path, body, key, status);
  }

  /**
   * 等待测试任务进入完成、失败或取消等终态。
   *
   * @param job 持久化后台任务记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode terminal(String job) throws Exception { // 等待测试任务进入完成、失败或取消等终态。
    for (int i = 0; i < 80; i++) {
      JsonNode j = call("GET", "/jobs/" + job, null, null, 200);
      if (Set.of("completed", "failed_retryable", "failed", "cancelled")
          .contains(j.path("status").asText())) return j;
      Thread.sleep(50);
    }
    throw new AssertionError("任务超时");
  }

  /**
   * 准备同时包含客观题与主观题的测试试卷。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  String mixedPaper() { // 准备同时包含客观题与主观题的测试试卷。
    String qid = id(), qv = id(), pid = id(), pv = id();
    ObjectNode q =
        obj(
            "id",
            qid,
            "versionId",
            qv,
            "subjectId",
            MATH,
            "knowledgeId",
            "40000000-0000-4000-8000-000000000001",
            "kind",
            "text",
            "stem",
            "解释导数的含义。",
            "options",
            arr(),
            "difficulty",
            "medium",
            "maxScore",
            10,
            "sources",
            arr());
    db.create(
        "questions",
        qv,
        "public",
        obj(
            "question",
            q,
            "correctAnswer",
            obj("kind", "text", "content", "导数表示局部变化率。"),
            "explanation",
            obj(),
            "year",
            2026));
    JsonNode paper =
        obj(
            "id",
            pid,
            "versionId",
            pv,
            "title",
            "测试混合题型试卷",
            "subject",
            "math",
            "examType",
            "math1",
            "year",
            2027,
            "durationMinutes",
            30,
            "maxScore",
            15,
            "questionCount",
            2,
            "sources",
            arr());
    db.create(
        "papers",
        pv,
        "public",
        obj("paper", paper, "questionVersionIds", arr("51000000-0000-4000-8000-000000000001", qv)));
    return pv;
  }

  /**
   * 创建并提交混合题型考试，用于验证部分评分与完整评分。
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode submitMixedExam() throws Exception { // 创建并提交混合题型考试，用于验证部分评分与完整评分。
    String paper = mixedPaper();
    JsonNode s = post("/mock-exams/sessions", obj("paperVersionId", paper, "requestId", id()), 201);
    String sid = s.path("id").asText();
    for (JsonNode q : s.path("questions")) {
      String key = id();
      JsonNode answer =
          q.path("kind").asText().equals("text")
              ? obj("kind", "text", "content", "导数是局部瞬时变化率。")
              : obj("kind", "singleChoice", "optionId", "B");
      call(
          "PUT",
          "/mock-exams/sessions/" + sid + "/answers/" + q.path("id").asText(),
          obj("answer", answer, "version", 0, "requestId", key),
          key,
          200);
    }
    s = call("GET", "/mock-exams/sessions/" + sid, null, null, 200);
    JsonNode accepted =
        post("/mock-exams/sessions/" + sid + "/submit", obj("version", s.get("version")), 202);
    return obj("sessionId", sid, "job", terminal(accepted.path("jobId").asText()));
  }

  /**
   * 验证主观题评分成功后保存成绩和对应快照。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(1)
  void successfulSubjectiveGradingAndScoreSnapshot() throws Exception { // 验证主观题评分成功后保存成绩和对应快照。
    JsonNode completed = submitMixedExam().path("job");
    assertEquals("completed", completed.path("status").asText());
    JsonNode r = completed.get("result");
    assertEquals(5, r.path("objectiveScore").asDouble());
    assertEquals(8, r.path("subjectiveEstimate").asDouble());
    assertEquals(13, r.path("totalScore").asDouble());
    assertEquals("test-provider", r.path("modelVersion").asText());
    assertTrue(r.path("scoreSnapshotId").isTextual());
  }

  /**
   * 验证主观题评分失败时保留客观题结果，不输出不完整总分。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(2)
  void failedSubjectiveGradingRetainsObjectiveButNoTotal() throws Exception { // 验证主观题评分失败时保留客观题结果，不输出不完整总分。
    provider.failScore = true;
    JsonNode submission = submitMixedExam();
    assertEquals("failed_retryable", submission.path("job").path("status").asText());
    JsonNode r =
        call(
            "GET",
            "/mock-exams/sessions/" + submission.path("sessionId").asText() + "/result",
            null,
            null,
            200);
    assertEquals(5, r.path("objectiveScore").asDouble());
    assertEquals("failed_retryable", r.path("scoringStatus").asText());
    assertTrue(r.path("totalScore").isNull());
    assertTrue(r.path("scoreSnapshotId").isNull());
    assertEquals(1, r.path("dimensions").size());
    assertTrue(r.path("dimensions").path(0).hasNonNull("questionId"));
    JsonNode batch = call("GET", "/analytics/training-sequence", null, null, 200);
    for (JsonNode row : batch.path("items"))
      assertNotEquals(submission.path("sessionId").asText(), row.path("sessionId").asText());
  }

  /**
   * 验证模型调用进行中取消任务后，迟到结果不能覆盖取消状态。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(3)
  void cancelDuringProviderCallPreventsLateResult() throws Exception { // 验证模型调用进行中取消任务后，迟到结果不能覆盖取消状态。
    provider.gate = new CountDownLatch(1);
    provider.started = new CountDownLatch(1);
    JsonNode c = post("/qa/conversations", obj("subjectId", MATH), 201);
    JsonNode a =
        post(
            "/qa/conversations/" + c.path("id").asText() + "/messages",
            obj("subjectId", MATH, "text", "如何理解导数？", "requestId", id(), "contextVersion", 1),
            202);
    assertTrue(provider.started.await(3, TimeUnit.SECONDS));
    String mid = a.path("messageId").asText();
    JsonNode m = call("GET", "/qa/messages/" + mid, null, null, 200);
    long start = System.currentTimeMillis();
    call("POST", "/qa/messages/" + mid + "/cancel", obj("version", m.get("version")), null, 200);
    assertTrue(System.currentTimeMillis() - start < 2000, "取消不应等待模型结束");
    provider.gate.countDown();
    Thread.sleep(100);
    JsonNode job = terminal(a.path("jobId").asText());
    assertEquals("cancelled", job.path("status").asText());
    assertTrue(job.path("result").isNull());
    m = call("GET", "/qa/messages/" + mid, null, null, 200);
    assertEquals("cancelled", m.path("status").asText());
    assertTrue(m.path("guidance").isNull());
    JsonNode next =
        post(
            "/qa/conversations/" + c.path("id").asText() + "/messages",
            obj("subjectId", MATH, "text", "继续讲解", "requestId", id(), "contextVersion", 2),
            202);
    assertEquals("completed", terminal(next.path("jobId").asText()).path("status").asText());
  }

  /**
   * 验证数字人对话按 contextId 复用历史，并在新会话中隔离旧历史。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(4)
  void avatarConversationKeepsHistoryPerContext() throws Exception { // 验证数字人对话按 contextId 复用历史，并在新会话中隔离旧历史。
    String context = id();
    provider.lastAvatarPrompt = null;
    JsonNode first =
        post("/avatar/interactions", obj("text", "第一句话", "contextId", context), 202);
    assertEquals("completed", terminal(first.path("jobId").asText()).path("status").asText());
    assertTrue(provider.lastAvatarPrompt.contains("第一句话"));
    assertTrue(provider.lastAvatarPrompt.contains("同一会话历史：无"));

    JsonNode second =
        post("/avatar/interactions", obj("text", "第二句话", "contextId", context), 202);
    assertEquals("completed", terminal(second.path("jobId").asText()).path("status").asText());
    assertTrue(provider.lastAvatarPrompt.contains("用户：第一句话"));
    assertTrue(provider.lastAvatarPrompt.contains("用户说：第二句话"));

    JsonNode other =
        post("/avatar/interactions", obj("text", "换个话题", "contextId", id()), 202);
    assertEquals("completed", terminal(other.path("jobId").asText()).path("status").asText());
    assertTrue(provider.lastAvatarPrompt.contains("同一会话历史：无"));
    assertFalse(provider.lastAvatarPrompt.contains("第一句话"));
  }
}
