/**
 * 文件说明：院校目录分页、筛选条件及推荐对比接口契约的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.catalog.ProfessionalCategories;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.exam.ExamDeadlineService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 院校目录分页、筛选条件及推荐对比接口契约的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code org.springframework.jdbc.core.JdbcTemplate verificationJdbc}；{@code org.springframework.transaction.PlatformTransactionManager transactionManager}；{@code com.kaoyan.ai.service.exam.ExamDeadlineService deadlineService}；{@code MockMvc mvc}；{@code ContractRegistry contract}；{@code RecordRepository db}。</p>
 */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:flows;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "app.local-student-password=LocalStudy2026!",
      "app.seed-local=true",
      "app.policy-online.enabled=false",
      "app.global-search.enabled=false",
      "app.global-search.sync-enabled=false",
      "app.elasticsearch.enabled=false",
      "app.elasticsearch.sync.enabled=false",
      "app.learning.kafka.enabled=false",
      "app.mq.enabled=false",
      "app.cache.redis-enabled=false",
      "app.files-directory=./target/test-private-files"
    })
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@org.springframework.test.context.TestExecutionListeners(
    listeners = {
      org.springframework.test.context.support.DependencyInjectionTestExecutionListener.class,
      org.springframework.test.context.web.ServletTestExecutionListener.class
    },
    mergeMode = org.springframework.test.context.TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
class BackendContractTests {
  @Test
  void savedEducationFeedsPersonalizedSchoolRecommendation() throws Exception {
    Client client = login("student");
    ObjectNode input = ((ObjectNode) call(client, "GET", "/profile", null, null, 200)).deepCopy();
    input.remove(List.of("user", "activePlanId"));
    input.put("undergraduateSchool", "成都测试大学").put("undergraduateMajor", "软件工程");
    call(client, "PUT", "/profile", input, null, 200);
    JsonNode restored = call(client, "GET", "/profile", null, null, 200);
    assertEquals("成都测试大学", restored.path("undergraduateSchool").asText());
    assertEquals("软件工程", restored.path("undergraduateMajor").asText());
    assertEquals(input.path("targetProgramId"), restored.path("targetProgramId"));
    JsonNode result = call(client, "POST", "/schools/recommendations", obj(
        "undergraduateSchool", restored.path("undergraduateSchool"),
        "undergraduateMajor", restored.path("undergraduateMajor"), "year", 2026,
        "estimatedScore", 350, "difficulty", "medium", "regions", arr("江苏")), null, 200);
    assertFalse(result.path("items").isEmpty());
    assertEquals(4, result.path("items").get(0).path("factors").size());
  }

  @Test
  void schoolScoreGapTiersUseReferenceLineBeforePagination() throws Exception {
    Client client = login("student");
    String major = "ScoreGapBoundary" + UUID.randomUUID();
    for (Integer line : Arrays.asList(351, 350, 331, 330, 311, 310, 300, null)) {
      String id = UUID.randomUUID().toString();
      ObjectNode program = db.publicGet("programs", PROGRAM).deepCopy();
      program.put("id", id).put("year", 2099).put("major", major).put("difficulty", "hard");
      if (line == null) program.putNull("scoreLine");
      else program.put("scoreLine", line);
      db.create("programs", id, "public", program);
    }
    String query = "/schools/programs?year=2099&major=" + major + "&score=340&scoreGap=true";
    JsonNode all = call(client, "GET", query, null, null, 200);
    assertEquals(6, all.path("total").asInt());
    for (String tier : List.of("hard", "medium", "easy")) {
      JsonNode result = call(client, "GET", query + "&difficulty=" + tier + "&pageSize=1", null, null, 200);
      assertEquals(2, result.path("total").asInt());
      JsonNode second = call(client, "GET", query + "&difficulty=" + tier + "&pageSize=1&page=2", null, null, 200);
      Set<Integer> lines = new HashSet<>();
      for (JsonNode row : List.of(result.path("items").get(0), second.path("items").get(0))) {
        assertEquals(tier, row.path("difficulty").asText());
        lines.add(row.path("scoreLine").asInt());
      }
      assertEquals(switch (tier) {
        case "hard" -> Set.of(350, 331);
        case "medium" -> Set.of(330, 311);
        default -> Set.of(310, 300);
      }, lines);
    }
    JsonNode legacy = call(client, "GET", "/schools/programs?year=2099&major=" + major + "&score=340&difficulty=hard", null, null, 200);
    assertEquals(6, legacy.path("total").asInt());
    call(client, "GET", "/schools/programs?year=2099&scoreGap=true", null, null, 400);
  }

  @Test
  void categoryKnowledgeIsSharedAcrossMajorsSchoolsAndYears() throws Exception {
    Client client = login("student");
    JsonNode expected = call(client, "GET", "/professional-courses/subjects?discipline=computer", null, null, 200);
    assertEquals(declaredSubjects("computer"), expected.path("items").size());
    String[] names = {"人工智能", "软件工程", "计算机科学与技术"};
    for (int index = 0; index < names.length; index++) {
      String id = UUID.randomUUID().toString();
      ObjectNode record = db.publicGet("programs", PROGRAM).deepCopy();
      record.put("id", id).put("schoolName", "类别共享测试大学" + index)
          .put("major", names[index]).put("programName", names[index]).put("year", 2024 + index * 3);
      db.create("programs", id, "public", record);
      ObjectNode input = ((ObjectNode) call(client, "GET", "/profile", null, null, 200)).deepCopy();
      input.remove(List.of("user", "activePlanId"));
      input.put("targetProgramId", id);
      call(client, "PUT", "/profile", input, null, 200);
      JsonNode actual = call(client, "GET", "/professional-courses/subjects?discipline=computer&programId="
          + id + "&year=" + (2024 + index * 3), null, null, 200);
      assertEquals(expected, actual);
      assertEquals(id, db.get("profiles", USER, USER).path("targetProgramId").asText());
    }
    String shared = expected.path("items").get(0).path("id").asText();
    JsonNode knowledge = call(client, "GET", "/professional-courses/knowledge?subjectId=" + shared, null, null, 200);
    assertEquals("discipline", knowledge.path("scope").asText());
    assertFalse(knowledge.has("year"));
    assertFalse(knowledge.path("nodes").isEmpty());
    JsonNode clinical = call(client, "GET", "/professional-courses/subjects?discipline=clinicalMedicine", null, null, 200);
    assertEquals(declaredSubjects("clinicalMedicine"), clinical.path("items").size());
    clinical.path("items").forEach(item -> assertNotEquals(shared, item.path("id").asText()));
  }

  /** 学科科目数从维护源读取，避免新增课程后断言过期。 */
  private static int declaredSubjects(String discipline) {
    for (JsonNode category : ProfessionalCategories.definitions().path("categories"))
      if (discipline.equals(category.path("key").asText())) return category.path("subjects").size();
    throw new IllegalArgumentException("未配置的学科：" + discipline);
  }
  @Test
  void searchMajorCanBeSavedAsTargetAndRestoredAfterLogin() throws Exception {
    Client client = login("student");
    JsonNode detail = call(client, "GET", "/schools/programs/" + PROGRAM, null, null, 200);
    assertEquals("MAJOR", detail.path("bizType").asText());
    assertEquals(PROGRAM, detail.path("data").path("id").asText());
    ObjectNode input = ((ObjectNode) call(client, "GET", "/profile", null, null, 200)).deepCopy();
    input.remove(List.of("user", "activePlanId"));
    input.put("targetProgramId", PROGRAM);
    call(client, "PUT", "/profile", input, null, 200);
    assertEquals(PROGRAM, db.get("profiles", USER, USER).path("targetProgramId").asText());
    call(client, "POST", "/session/logout", null, null, 204);
    Client nextLogin = login("student");
    JsonNode restored = call(nextLogin, "GET", "/profile", null, null, 200);
    assertEquals(PROGRAM, restored.path("targetProgramId").asText());
    String year = detail.path("data").path("year").asText();
    JsonNode subjects = call(nextLogin, "GET", "/professional-courses/subjects?discipline=computer&programId="
        + PROGRAM + "&year=" + year, null, null, 200);
    assertFalse(subjects.path("items").isEmpty());
    subjects.path("items").forEach(s -> {
      assertEquals("discipline", s.path("scope").asText());
      assertEquals("computer", s.path("discipline").asText());
      assertFalse(s.has("programId"));
      assertFalse(s.has("year"));
    });
    input = ((ObjectNode) restored).deepCopy();
    input.remove(List.of("user", "activePlanId"));
    input.put("targetProgramId", PROGRAM2);
    call(nextLogin, "PUT", "/profile", input, null, 200);
    assertEquals(PROGRAM2, call(nextLogin, "GET", "/profile", null, null, 200).path("targetProgramId").asText());
  }
  @Autowired org.springframework.jdbc.core.JdbcTemplate verificationJdbc;
  /**
   * 在测试执行前准备账号、模拟服务或数据库初始状态。
   *
   * @param info 当前任务或用户的状态信息
   */
  @BeforeEach
  void before(TestInfo info) { // 在测试执行前准备账号、模拟服务或数据库初始状态。
    System.out.println("业务验证开始：" + info.getDisplayName());
  }

  /**
   * 在测试执行后清理创建的资源，避免影响其他用例。
   *
   * @param info 当前任务或用户的状态信息
   */
  @AfterEach
  void after(TestInfo info) { // 在测试执行后清理创建的资源，避免影响其他用例。
    System.out.println("业务验证结束：" + info.getDisplayName());
  }

  @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
  @Autowired com.kaoyan.ai.service.exam.ExamDeadlineService deadlineService;
  @Autowired MockMvc mvc;
  @Autowired ContractRegistry contract;
  @Autowired RecordRepository db;
  static final String PREFIX = "/api/v1";
  static final String KID = "40000000-0000-4000-8000-000000000001";
  static final String PV = "61000000-0000-4000-8000-000000000001";
  static final ArrayNode LOG = arr();

  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  private static class Client {
    final String source = java.util.UUID.randomUUID().toString();
    MockHttpSession session;
    String csrf;
    String login;
  }

  /**
   * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 处理得到的 {@code Client} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  Client login(String name) throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
    Client c = new Client();
    c.login = name;
    call(c, "GET", "/session/csrf", null, null, 200);
    JsonNode user =
        call(
            c,
            "POST",
            "/session/login",
            obj("email", name + "@example.test", "password", "LocalStudy2026!"),
            null,
            200);
    assertEquals(name + "@example.test", user.path("email").asText());
    call(c, "GET", "/session/csrf", null, null, 200);
    return c;
  }

  /**
   * 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param expected 用于判定的标准答案
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode call(Client c, String method, String path, JsonNode body, String key, int expected)
      throws Exception { // 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
    return call(c, method, path, body, key, expected, true);
  }

  /**
   * 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param expected 用于判定的标准答案
   * @param csrf 测试请求需要携带的 CSRF 令牌
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode call(
      Client c, String method, String path, JsonNode body, String key, int expected, boolean csrf)
      throws Exception { // 统一执行测试 HTTP 请求，携带当前客户端状态并解析响应。
    MockHttpServletRequestBuilder b =
        request(HttpMethod.valueOf(method), java.net.URI.create(PREFIX + path));
    b.with(request -> { request.setRemoteAddr(c.source); return request; });
    if (c.session != null) b.session(c.session);
    if (csrf && c.csrf != null) b.header("X-CSRF-Token", c.csrf);
    if (key != null) b.header("Idempotency-Key", key);
    if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    MvcResult result = mvc.perform(b).andReturn();
    c.session = (MockHttpSession) result.getRequest().getSession(false);
    String raw = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    synchronized (LOG) {
      LOG.add(
          obj(
              "method",
              method,
              "path",
              path,
              "body",
              body,
              "expectedStatus",
              expected,
              "actualStatus",
              result.getResponse().getStatus()));
    }
    assertEquals(expected, result.getResponse().getStatus(), method + " " + path + " " + raw);
    if (expected == 204) {
      assertEquals("", raw);
      return com.fasterxml.jackson.databind.node.NullNode.instance;
    }
    JsonNode n = parse(raw);
    assertTrue(n.path("traceId").isTextual());
    assertFalse(raw.contains("password_hash"));
    if (expected < 300) {
      assertEquals("OK", n.path("code").asText());
      assertFalse(n.path("data").isNull());
      if (path.startsWith("/session/csrf")) c.csrf = n.path("data").path("token").asText();
      return n.get("data");
    }
    assertTrue(n.path("data").isNull());
    return n;
  }

  /**
   * 构造带测试会话、CSRF 和请求正文的写操作，并取得响应。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode write(Client c, String path, JsonNode body, int status) throws Exception { // 构造带测试会话、CSRF 和请求正文的写操作，并取得响应。
    String key =
        body.has("requestId")
            ? body.path("requestId").asText()
            : body.has("eventId") ? body.path("eventId").asText() : id();
    return call(c, "POST", path, body, key, status);
  }

  /**
   * 轮询或读取测试后台任务，供异步流程断言使用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param accepted 是否接受好友申请或用户协议
   * @param success 测试模型是否按成功分支返回
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode job(Client c, JsonNode accepted, boolean success) throws Exception { // 轮询或读取测试后台任务，供异步流程断言使用。
    String jid = accepted.path("jobId").asText();
    long until = System.currentTimeMillis() + 12000;
    JsonNode current = null;
    while (System.currentTimeMillis() < until) {
      current = call(c, "GET", "/jobs/" + jid, null, null, 200);
      String state = current.path("status").asText();
      if (Set.of("completed", "failed", "failed_retryable", "cancelled").contains(state)) {
        if (success) assertEquals("completed", state, current.toString());
        else {
          assertEquals("failed_retryable", state, current.toString());
          assertEquals("DEPENDENCY_UNAVAILABLE", current.path("error").path("code").asText());
        }
        return current;
      }
      Thread.sleep(100);
    }
    throw new AssertionError("任务未在测试期限完成：" + current);
  }

  /**
   * 创建测试练习会话，返回后续提交和判分需要的数据。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode newPractice(Client c) throws Exception { // 创建测试练习会话，返回后续提交和判分需要的数据。
    return write(
        c,
        "/practice/sessions",
        obj("type", "daily", "subjectId", MATH, "knowledgeId", null, "difficulty", "medium"),
        201);
  }

  /**
   * 创建测试学习计划，供确认、调整和任务完成用例使用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode newPlan(Client c) throws Exception { // 创建测试学习计划，供确认、调整和任务完成用例使用。
    JsonNode p = call(c, "GET", "/profile", null, null, 200);
    JsonNode accepted =
        write(
            c,
            "/plans",
            obj(
                "profileVersion",
                p.get("version"),
                "targetDate",
                today().plusDays(14).toString(),
                "dailyMinutes",
                120,
                "baseline",
                arr(obj("subjectId", MATH, "score", 60, "maxScore", 150))),
            202);
    return job(c, accepted, true).path("result").path("plan");
  }

  /**
   * 验证登录、CSRF 和个人资源归属校验共同生效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(1)
  void loginCsrfAndOwnership() throws Exception { // 验证登录、CSRF 和个人资源归属校验共同生效。
    Client c = new Client();
    call(c, "GET", "/profile", null, null, 401);
    call(c, "GET", "/session/csrf", null, null, 200);
    call(
        c,
        "POST",
        "/session/login",
        obj("email", "student@example.test", "password", "LocalStudy2026!"),
        null,
        403,
        false);
    call(
        c,
        "POST",
        "/session/login",
        obj("email", "student@example.test", "password", "wrongpassword"),
        null,
        401);
    String token = c.csrf;
    call(
        c,
        "POST",
        "/session/login",
        obj("email", "student@example.test", "password", "LocalStudy2026!"),
        null,
        200);
    call(c, "POST", "/session/logout", null, null, 403);
    call(c, "GET", "/session/csrf", null, null, 200);
    assertNotEquals(token, c.csrf);
    JsonNode profile = call(c, "GET", "/profile", null, null, 200);
    assertEquals(USER, profile.path("user").path("id").asText());
    JsonNode practice = newPractice(c);
    Client other = login("student2");
    call(other, "GET", "/practice/sessions/" + practice.path("id").asText(), null, null, 404);
    call(c, "POST", "/session/logout", null, null, 204);
    c.session = null;
    c.csrf = null;
    call(c, "GET", "/profile", null, null, 401);
  }

  /**
   * 验证接口严格校验输入字段及资源版本，拒绝不合约定的请求。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(2)
  void contractStrictValidationAndVersions() throws Exception { // 验证接口严格校验输入字段及资源版本，拒绝不合约定的请求。
    Client c = login("student");
    JsonNode p = call(c, "GET", "/profile", null, null, 200);
    ObjectNode body =
        obj(
            "undergraduateMajor",
            "软件工程",
            "targetProgramId",
            PROGRAM,
            "targetDate",
            today().plusDays(60).toString(),
            "dailyMinutes",
            120,
            "timezone",
            "Asia/Shanghai",
            "baseline",
            arr(),
            "version",
            p.get("version"));
    JsonNode saved = call(c, "PUT", "/profile", body, null, 200);
    assertEquals(p.path("version").asInt() + 1, saved.path("version").asInt());
    call(c, "PUT", "/profile", body, null, 409);
    body.put("userId", USER);
    call(c, "PUT", "/profile", body, null, 400);
    call(c, "GET", "/schools/programs?year=2027&userId=" + USER, null, null, 400);
    call(c, "GET", "/practice/sessions/not-a-uuid", null, null, 400);
    call(
        c,
        "POST",
        "/practice/sessions",
        obj("type", "special", "subjectId", MATH, "knowledgeId", null, "difficulty", "medium"),
        id(),
        400);
    call(
        c,
        "POST",
        "/interviews",
        obj(
            "programId",
            PROGRAM,
            "mode",
            "english",
            "language",
            "zh-CN",
            "duration",
            300,
            "consent",
            true),
        id(),
        400);
    call(
        c,
        "GET",
        "/analytics/dashboard?from=2026-02-30&to=2026-03-01&timezone=Asia%2FShanghai",
        null,
        null,
        400);
  }

  /**
   * 验证导入目录按页返回，并保留原始目录证据。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  void importedCatalogReturnsFirstPageAndPreservesOriginalDirectory() throws Exception { // 验证导入目录按页返回，并保留原始目录证据。
    Client c = login("student");
    JsonNode page = call(c, "GET", "/schools/programs?year=2026&page=1", null, null, 200);
    assertEquals(20, page.path("items").size());
    assertTrue(page.path("total").asInt() > 20);
    String id = "0a3837ea-dc47-5090-9562-7367fdeb1336";
    JsonNode imported = call(c, "GET", "/schools/programs/" + id + "/facts?year=2026",
        null, null, 200).path("program");
    assertEquals("hard", imported.path("difficulty").asText());
    assertFalse(imported.has("systemTier"));
    JsonNode original = parse(verificationJdbc.queryForObject(
        "SELECT original_payload FROM program_catalog_archive WHERE program_id = ?", String.class, id));
    assertEquals("top", original.path("difficulty").asText());
    assertEquals("T0", original.path("systemTier").asText());
  }

  /**
   * 验证择校筛选条件、推荐及对比使用一致的数据证据。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  void schoolOptionsRecommendationAndComparisonUseSameEvidence() throws Exception { // 验证择校筛选条件、推荐及对比使用一致的数据证据。
    Client c = login("student");
    JsonNode options = call(c, "GET", "/schools/options?year=2026", null, null, 200);
    assertEquals(2026, options.path("selectedYear").asInt());
    assertTrue(options.path("years").toString().contains("2026"));
    assertTrue(options.path("regions").toString().contains("江苏"));
    ObjectNode input = obj("undergraduateMajor", "软件工程", "regions", arr("江苏"),
        "year", 2026, "estimatedScore", 350, "difficulty", "medium", "page", 1, "pageSize", 10);
    JsonNode recommendations = call(c, "POST", "/schools/recommendations", input, null, 200);
    assertTrue(recommendations.path("items").size() >= 2);
    for (JsonNode item : recommendations.path("items")) {
      assertEquals(4, item.path("factors").size());
      assertTrue(item.has("missingFields"));
      assertFalse(item.has("probability"));
    }
    String first = recommendations.path("items").get(0).path("program").path("id").asText();
    String second = recommendations.path("items").get(1).path("program").path("id").asText();
    JsonNode comparison = call(c, "POST", "/schools/comparisons", obj("programIds", arr(first, second),
        "year", 2026, "undergraduateMajor", "软件工程", "estimatedScore", 350, "difficulty", "medium"), null, 200);
    assertEquals(recommendations.path("items").get(0).path("referenceScore"), comparison.path("programs").get(0).path("analysis").path("referenceScore"));
    assertEquals(recommendations.path("items").get(0).path("scoreHistory"), comparison.path("programs").get(0).path("analysis").path("scoreHistory"));
    JsonNode empty = call(c, "GET", "/schools/options?year=2099", null, null, 200);
    assertEquals(0, empty.path("total").asInt());
    // 单段 /schools/{id} 现在是合法学校详情路由；保留“未知路由”测试原意。
    JsonNode missing = call(c, "GET", "/schools/no-such-endpoint/unknown", null, null, 404);
    assertEquals("NOT_FOUND", missing.path("code").asText());
    Files.createDirectories(Path.of("target/verification"));
    Files.writeString(Path.of("target/verification/school-decision-fixtures.json"), obj("options", options,
        "input", input, "recommendations", recommendations, "comparison", comparison).toPrettyString());
  }

  /**
   * 验证院校目录响应使用已有数据，不生成无依据的概率。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(3)
  void catalogsSchoolsAndNoInventedProbability() throws Exception { // 验证院校目录响应使用已有数据，不生成无依据的概率。
    Client c = login("student");
    JsonNode list =
        call(c, "GET", "/schools/programs?year=2027&page=1&pageSize=10", null, null, 200);
    assertEquals(10, list.path("total").asInt());
    JsonNode official = call(c, "GET",
        "/schools/programs?year=2026&region=%E6%B1%9F%E8%8B%8F&major=%E8%AE%A1%E7%AE%97%E6%9C%BA&score=350&pageSize=100",
        null, null, 200);
    JsonNode program = java.util.stream.StreamSupport.stream(official.path("items").spliterator(), false)
        .filter(row -> row.path("id").asText().equals("75000000-0000-4000-8000-000000000011"))
        .findFirst().orElseThrow();
    assertEquals("东南大学", program.path("schoolName").asText());
    assertEquals(344, program.path("scoreLine").asInt());
    assertTrue(program.path("enrollment").isNull());
    assertEquals("https://yzb.seu.edu.cn/2026/0928/c6674a584558/page.htm",
        program.path("sources").get(0).path("url").asText());
    JsonNode recommendations = call(c, "POST", "/schools/recommendations",
        obj("undergraduateMajor", "计算机", "year", 2027, "difficulty", "medium"), null, 200);
    assertTrue(java.util.stream.StreamSupport.stream(recommendations.path("items").spliterator(), false)
        .anyMatch(row -> row.path("program").path("region").asText().equals("上海")));
    recommendations.path("items").forEach(row -> assertTrue(row.path("matchScore").isNull()));
    JsonNode ranked = call(c, "POST", "/schools/recommendations",
        obj("undergraduateMajor", "软件工程", "year", 2026, "regions", arr("江苏省"),
            "difficulty", "hard", "estimatedScore", 330), null, 200).path("items");
    assertEquals("reach", ranked.get(0).path("tier").asText());
    ranked.forEach(row -> assertEquals("江苏", row.path("program").path("region").asText()));
    JsonNode computerTechnology = java.util.stream.StreamSupport.stream(ranked.spliterator(), false)
        .filter(row -> row.path("program").path("id").asText().equals("75000000-0000-4000-8000-000000000011"))
        .findFirst().orElseThrow();
    assertEquals("计算机技术", computerTechnology.path("program").path("major").asText());
    assertEquals(337.5, computerTechnology.path("referenceScore").asDouble());
    assertEquals(-7.5, computerTechnology.path("scoreGap").asDouble());
    assertEquals("reach", computerTechnology.path("tier").asText());
    assertEquals(2024, computerTechnology.path("scoreHistory").get(0).path("year").asInt());
    assertEquals(2025, computerTechnology.path("scoreHistory").get(1).path("year").asInt());
    assertTrue(computerTechnology.path("scoreHistory").get(0).path("sources").size() > 0);
    JsonNode explicitTarget = call(c, "POST", "/schools/recommendations",
        obj("undergraduateMajor", "会计学", "targetMajor", "085404", "year", 2026,
            "regions", arr("江苏"), "difficulty", "medium", "estimatedScore", 350), null, 200).path("items");
    assertTrue(explicitTarget.size() > 0);
    explicitTarget.forEach(row -> assertTrue(row.path("program").path("programName").asText().startsWith("085404 ")));
    call(
        c,
        "POST",
        "/schools/recommendations",
        obj(
            "undergraduateMajor",
            "软件工程",
            "regions",
            arr("北京"),
            "year",
            2027,
            "estimatedScore",
            350,
            "difficulty",
            "medium"),
        null,
        200);
    call(
        c,
        "GET",
        "/schools/programs/" + PROGRAM + "/facts?year=2027&metricTypes=scoreLine,enrollment",
        null,
        null,
        200);
    call(
        c,
        "POST",
        "/schools/comparisons",
        obj("programIds", arr(PROGRAM, PROGRAM2), "year", 2027),
        null,
        200);
    JsonNode p = call(c, "GET", "/profile", null, null, 200);
    JsonNode j =
        job(
            c,
            write(
                c,
                "/schools/evaluations",
                obj(
                    "programId",
                    PROGRAM,
                    "estimatedScore",
                    350,
                    "profileVersion",
                    p.get("version")),
                202),
            true);
    JsonNode evaluation = j.get("result");
    assertEquals("insufficient_data", evaluation.path("status").asText());
    assertTrue(evaluation.path("probability").isNull());
    call(c, "GET", "/schools/evaluations/" + evaluation.path("id").asText(), null, null, 200);
  }

  /**
   * 验证课程查询正常工作，未配置模型时明确报告不可用。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(4)
  void publicProfessionalCoursesAndUnconfiguredModels() throws Exception { // 验证课程查询正常工作，未配置模型时明确报告不可用。
    Client c = login("student");
    JsonNode tree =
        call(
            c,
            "GET",
            "/public-courses/knowledge?subject=math&examType=math1&year=2027",
            null,
            null,
            200);
    contract.model("KnowledgeTree", tree);
    call(c, "GET", "/public-courses/exam-points?subject=math&type=highFrequency", null, null, 200);
    job(
        c,
        write(
            c,
            "/public-courses/explanations",
            obj("knowledgeId", KID, "level", "basic", "version", 1),
            202),
        false);
    job(
        c,
        write(
            c,
            "/public-courses/english/tasks",
            obj("type", "composition", "content", "I enjoy studying computer science."),
            202),
        false);
    job(
        c,
        write(c, "/public-courses/politics/tasks", obj("type", "syllabus", "year", 2027), 202),
        false);
    job(
        c,
        write(c, "/public-courses/math/tasks", obj("type", "guidance", "content", "如何求导？"), 202),
        false);
    call(
        c,
        "GET",
        "/professional-courses/subjects?discipline=computer&programId=" + PROGRAM + "&year=2027",
        null,
        null,
        200);
    call(
        c,
        "GET",
        "/professional-courses/knowledge?subjectId=" + PROFESSIONAL + "&bookEdition=local-v1",
        null,
        null,
        200);
    JsonNode questions =
        call(
            c,
            "GET",
            "/professional-courses/past-questions?subjectId=" + PROFESSIONAL + "&year=2026",
            null,
            null,
            200);
    assertFalse(questions.toString().contains("correctAnswer"));
    job(
        c,
        write(
            c,
            "/professional-courses/book-explanations",
            obj(
                "bookId",
                "70000000-0000-4000-8000-000000000001",
                "edition",
                "local-v1",
                "chapterId",
                "71000000-0000-4000-8000-000000000001",
                "question",
                "什么是顺序表？"),
            202),
        false);
    job(
        c,
        write(
            c,
            "/professional-courses/explanations",
            obj(
                "questionVersionId",
                questions.path("items").path(0).get("versionId"),
                "level",
                "basic"),
            202),
        false);
    job(
        c,
        write(
            c,
            "/professional-courses/predictions",
            obj(
                "subjectId",
                PROFESSIONAL,
                "targetYear",
                2027,
                "historyRange",
                obj("fromYear", 2020, "toYear", 2026)),
            202),
        true);
  }

  /**
   * 验证助手模式、每日打卡和提醒状态按约定处理。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(5)
  void avatarModesCheckinAndReminders() throws Exception { // 验证助手模式、每日打卡和提醒状态按约定处理。
    Client c = login("student");
    call(c, "GET", "/avatar/assets", null, null, 200);
    JsonNode prefs = call(c, "GET", "/avatar/preferences", null, null, 200);
    ObjectNode change = (ObjectNode) prefs.deepCopy();
    change.put("mode", "strict");
    call(c, "PUT", "/avatar/preferences", change, null, 200);
    JsonNode reminder = call(c, "GET", "/avatar/reminders", null, null, 200);
    call(c, "PUT", "/avatar/reminders", reminder, null, 200);
    String key = id();
    JsonNode body = obj("localDate", today().toString());
    JsonNode a = call(c, "POST", "/avatar/checkins", body, key, 201);
    JsonNode b = call(c, "POST", "/avatar/checkins", body, key, 201);
    assertEquals(a, b);
    call(
        c, "POST", "/avatar/checkins", obj("localDate", today().minusDays(1).toString()), key, 409);
    call(c, "GET", "/avatar/supervision?date=" + today(), null, null, 200);
    job(c, write(c, "/avatar/interactions", obj("text", "我有点紧张", "contextId", id()), 202), false);
  }

  /**
   * 验证练习评分、错题维护和重复提交幂等行为正确。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(6)
  void practiceGradingWrongItemsAndIdempotency() throws Exception { // 验证练习评分、错题维护和重复提交幂等行为正确。
    Client c = login("student");
    JsonNode session = newPractice(c);
    assertFalse(session.toString().contains("correctAnswer"));
    String sid = session.path("id").asText();
    call(c, "GET", "/practice/sessions/" + sid, null, null, 200);
    JsonNode q = session.path("questions").path(0);
    String key = id();
    ObjectNode body =
        obj(
            "questionVersionId",
            q.get("versionId"),
            "answer",
            obj("kind", "singleChoice", "optionId", "A"),
            "durationMs",
            1500,
            "changed",
            true,
            "requestId",
            key);
    JsonNode a = call(c, "POST", "/practice/sessions/" + sid + "/attempts", body, key, 201);
    assertFalse(a.path("correct").asBoolean());
    assertEquals("B", a.path("correctAnswer").path("optionId").asText());
    assertEquals(1, a.path("seq").asInt());
    assertEquals(1, a.path("attemptNo").asInt());
    assertEquals(1500, a.path("durationMs").asInt());
    assertTrue(a.path("changed").asBoolean());
    assertEquals(KID, a.path("knowledgeId").asText());
    assertEquals(a, call(c, "POST", "/practice/sessions/" + sid + "/attempts", body, key, 201));
    ((ObjectNode) body.get("answer")).put("optionId", "B");
    call(c, "POST", "/practice/sessions/" + sid + "/attempts", body, key, 409);
    body.put("requestId", id());
    JsonNode second = call(
        c,
        "POST",
        "/practice/sessions/" + sid + "/attempts",
        body,
        body.path("requestId").asText(),
        201);
    assertEquals(2, second.path("seq").asInt());
    assertEquals(2, second.path("attemptNo").asInt());
    JsonNode wrong = call(c, "GET", "/practice/wrong-items?subjectId=" + MATH, null, null, 200);
    assertTrue(wrong.path("total").asInt() > 0);
    call(
        c,
        "GET",
        "/practice/wrong-items/" + a.path("wrongItemId").asText() + "/history",
        null,
        null,
        200);
    call(
        c,
        "GET",
        "/practice/similar-questions?questionId="
            + q.path("id").asText()
            + "&knowledgeId="
            + KID
            + "&difficulty=medium",
        null,
        null,
        200);
    JsonNode legacyProgress = call(
        c,
        "GET",
        "/practice/knowledge-progress?subjectId=" + MATH + "&timeRange=all",
        null,
        null,
        200);
    for (JsonNode item : legacyProgress.path("items"))
      assertEquals(Set.of("knowledgeId", "attemptCount", "correctCount", "mastery"),
          MAPPER.convertValue(item, Map.class).keySet());
    JsonNode estimate = call(c, "GET", "/analytics/mastery-estimates?subjectId=" + MATH,
        null, null, 200).path("items").path(0);
    assertEquals("rule", estimate.path("source").asText());
    assertTrue(estimate.path("confidence").isNull());
    assertTrue(estimate.path("stddev").isNull());
    assertTrue(estimate.path("weight").isNull());
    assertTrue(estimate.path("mastery").isNumber());
    JsonNode recommendation = call(c, "GET", "/analytics/recommendations?subjectId=" + MATH,
        null, null, 200).path("items").path(0);
    assertEquals("rule", recommendation.path("source").asText());
    assertEquals("RECENT_ERRORS", recommendation.path("reason").path("code").asText());
    assertTrue(recommendation.hasNonNull("modelVersion"));
  }

  /**
   * 验证学习计划草稿、确认、任务完成和调整流程衔接正确。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(7)
  void planDraftConfirmCompletionAdjustment() throws Exception { // 验证学习计划草稿、确认、任务完成和调整流程衔接正确。
    Client c = login("student");
    JsonNode p = newPlan(c);
    String pid = p.path("id").asText();
    assertEquals("draft", p.path("status").asText());
    JsonNode task = p.path("tasks").path(0);
    JsonNode patched =
        call(
            c,
            "PATCH",
            "/plans/" + pid + "/tasks/" + task.path("id").asText(),
            obj("content", "导数专项复习", "version", task.get("version")),
            null,
            200);
    JsonNode fresh =
        call(c, "GET", "/plans/" + pid + "?view=week&date=" + today(), null, null, 200);
    JsonNode active =
        write(c, "/plans/" + pid + "/confirm", obj("version", fresh.get("version")), 200);
    JsonNode activePatched =
        call(
            c,
            "PATCH",
            "/plans/" + pid + "/tasks/" + task.path("id").asText(),
            obj("content", "生效任务允许改期", "version", patched.get("version")),
            null,
            200);
    assertEquals("生效任务允许改期", activePatched.path("content").asText());
    write(
        c,
        "/plans/" + pid + "/tasks/" + task.path("id").asText() + "/complete",
        obj("version", activePatched.get("version"), "eventId", id()),
        200);
    JsonNode progress =
        call(c, "GET", "/plans/" + pid + "/progress?timeRange=all", null, null, 200);
    assertEquals(1, progress.path("completedTasks").asInt());
    JsonNode adjustment =
        job(
            c,
            write(
                c,
                "/plans/" + pid + "/adjustments",
                obj(
                    "reason",
                    "调整时间预算",
                    "timeBudget",
                    90,
                    "progressVersion",
                    progress.get("version")),
                202),
            true);
    assertEquals("draft", adjustment.path("result").path("plan").path("status").asText());
    JsonNode profile = call(c, "GET", "/profile", null, null, 200);
    assertEquals(pid, profile.path("activePlanId").asText());
  }

  /**
   * 验证模拟考试保存恢复、交卷、成绩、排名及估分流程正确。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(8)
  void mockExamSaveResumeSubmitScoreRankAndEstimate() throws Exception { // 验证模拟考试保存恢复、交卷、成绩、排名及估分流程正确。
    Client c = login("student");
    call(c, "GET", "/mock-exams/papers?subject=math&examType=math1&year=2027", null, null, 200);
    JsonNode s =
        write(c, "/mock-exams/sessions", obj("paperVersionId", PV, "requestId", id()), 201);
    String sid = s.path("id").asText();
    assertFalse(s.toString().contains("correctAnswer"));
    JsonNode q = s.path("questions").path(0);
    String url = "/mock-exams/sessions/" + sid + "/answers/" + q.path("id").asText();
    String key = id();
    ObjectNode body =
        obj("answer", obj("kind", "singleChoice", "optionId", "B"), "version", 0, "requestId", key,
            "durationMs", 1200);
    call(c, "PUT", url, body, key, 200);
    call(c, "PUT", url, body, key, 200);
    String badKey = id();
    ObjectNode bad = body.deepCopy();
    bad.put("requestId", badKey);
    call(c, "PUT", url, bad, badKey, 409);
    JsonNode resumed = call(c, "GET", "/mock-exams/sessions/" + sid, null, null, 200);
    assertEquals(1, resumed.path("answers").size());
    String skippedId = s.path("questions").path(1).path("id").asText();
    String skipKey = id();
    call(c, "PUT", "/mock-exams/sessions/" + sid + "/answers/" + skippedId,
        obj("answer", null, "status", "skipped", "version", 0, "requestId", skipKey), skipKey, 200);
    resumed = call(c, "GET", "/mock-exams/sessions/" + sid, null, null, 200);
    JsonNode submit =
        write(
            c,
            "/mock-exams/sessions/" + sid + "/submit",
            obj("version", resumed.get("version")),
            202);
    assertEquals(
        "submitted",
        call(c, "GET", "/mock-exams/sessions/" + sid, null, null, 200).path("status").asText());
    bad.put("version", 1);
    badKey = id();
    bad.put("requestId", badKey);
    call(c, "PUT", url, bad, badKey, 409);
    JsonNode scored = job(c, submit, true).get("result");
    assertEquals(5, scored.path("totalScore").asDouble());
    assertEquals(q.path("id"), scored.path("dimensions").path(0).path("questionId"));
    JsonNode answers = call(c, "GET", "/mock-exams/sessions/" + sid, null, null, 200).path("answers");
    assertEquals(3, answers.size());
    assertEquals(q.path("versionId"), answers.path(0).path("questionVersionId"));
    assertEquals(q.path("knowledgeId"), answers.path(0).path("knowledgeId"));
    assertTrue(answers.path(0).path("correct").asBoolean());
    assertEquals(5, answers.path(0).path("score").asDouble());
    assertEquals(1200, answers.path(0).path("durationMs").asInt());
    assertEquals("skipped", answers.path(1).path("status").asText());
    assertEquals("unanswered", answers.path(2).path("status").asText());
    assertTrue(answers.path(2).path("correct").isNull());
    String export = "/analytics/training-sequence?subjectId=" + MATH + "&pageSize=100";
    JsonNode batch = call(c, "GET", export, null, null, 200);
    assertEquals(batch, call(c, "GET", export + "&asOf=" + batch.path("asOf").asText(), null, null, 200));
    int examRows = 0;
    for (JsonNode event : batch.path("items")) {
      assertFalse(event.has("answer"));
      assertFalse(event.has("correctAnswer"));
      assertFalse(event.has("explanation"));
      assertEquals(64, event.path("userId").asText().length());
      if (sid.equals(event.path("sessionId").asText())) {
        assertEquals("exam", event.path("source").asText());
        assertEquals("answered".equals(event.path("status").asText()), event.path("correct").isBoolean());
        examRows++;
      }
    }
    assertEquals(3, examRows);
    JsonNode otherBatch = call(login("student2"), "GET", export, null, null, 200);
    for (JsonNode event : otherBatch.path("items")) assertNotEquals(sid, event.path("sessionId").asText());
    call(c, "GET", "/mock-exams/sessions/" + sid + "/result", null, null, 200);
    JsonNode attempts =
        call(
            c,
            "GET",
            "/mock-exams/papers/60000000-0000-4000-8000-000000000001/attempts?paperVersionId=" + PV,
            null,
            null,
            200);
    assertEquals(1, attempts.path("total").asInt());
    JsonNode attempt = attempts.path("items").path(0);
    assertEquals(sid, attempt.path("sessionId").asText());
    assertEquals("completed", attempt.path("scoringStatus").asText());
    assertEquals(5, attempt.path("totalScore").asDouble());
    assertEquals(1, attempt.path("answeredCount").asInt());
    assertEquals(s.path("questions").size(), attempt.path("questionCount").asInt());
    assertEquals(
        "60000000-0000-4000-8000-000000000001", attempts.path("paper").path("id").asText());
    JsonNode otherAttempts =
        call(
            login("student2"),
            "GET",
            "/mock-exams/papers/60000000-0000-4000-8000-000000000001/attempts?paperVersionId=" + PV,
            null,
            null,
            200);
    for (JsonNode item : otherAttempts.path("items"))
      assertNotEquals(sid, item.path("sessionId").asText());
    call(
        c,
        "GET",
        "/mock-exams/papers/60000000-0000-4000-8000-000000000001/ranking?paperVersionId=" + PV,
        null,
        null,
        200);
    JsonNode profile = call(c, "GET", "/profile", null, null, 200);
    job(
        c,
        write(
            c,
            "/mock-exams/estimates",
            obj(
                "scoreSnapshotIds",
                arr(scored.get("scoreSnapshotId")),
                "profileVersion",
                profile.get("version")),
            202),
        true);
  }

  /**
   * 验证答疑版本、失败取消状态及文件私有访问约束生效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(9)
  void qaVersionFailureCancellationAndFilePrivacy() throws Exception { // 验证答疑版本、失败取消状态及文件私有访问约束生效。
    Client c = login("student");
    byte[] bytes =
        Base64.getDecoder()
            .decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jwZ0AAAAASUVORK5CYII=");
    MockMultipartFile upload = new MockMultipartFile("file", "sample.png", "image/png", bytes);
    MvcResult uploaded =
        mvc.perform(
                multipart(PREFIX + "/files")
                    .file(upload)
                    .param("purpose", "qaImage")
                    .session(c.session)
                    .header("X-CSRF-Token", c.csrf))
            .andReturn();
    assertEquals(201, uploaded.getResponse().getStatus());
    JsonNode f = parse(uploaded.getResponse().getContentAsString()).get("data");
    String fid = f.path("id").asText();
    assertEquals("sample.png", f.path("originalName").asText(), "上传响应应回显原始文件名");
    MvcResult downloaded =
        mvc.perform(get(PREFIX + "/files/" + fid).session(c.session)).andReturn();
    assertArrayEquals(bytes, downloaded.getResponse().getContentAsByteArray());
    String disposition = downloaded.getResponse().getHeader("Content-Disposition");
    assertTrue(disposition != null && disposition.contains("sample.png"),
        "下载响应应使用原始文件名而不是文件 id，实际为 " + disposition);
    assertEquals("private, no-store", downloaded.getResponse().getHeader("Cache-Control"));
    assertEquals("bytes", downloaded.getResponse().getHeader("Accept-Ranges"), "下载响应应声明支持 Range");
    assertEquals(bytes.length, downloaded.getResponse().getContentLength(), "整文件下载应带精确 Content-Length");
    String etag = downloaded.getResponse().getHeader("ETag");
    assertNotNull(etag, "下载响应应带 ETag 供缓存协商与断点续传使用");
    MvcResult head =
        mvc.perform(head(PREFIX + "/files/" + fid).session(c.session)).andReturn();
    // MockMvc 不模拟容器对 HEAD 的响应体抑制（真实 Tomcat 会丢弃），这里只校验响应头与长度语义。
    assertEquals(200, head.getResponse().getStatus(), "HEAD 应返回同样的状态码");
    assertEquals(bytes.length, head.getResponse().getContentLength(), "HEAD 应给出与 GET 一致的 Content-Length");
    assertEquals("bytes", head.getResponse().getHeader("Accept-Ranges"), "HEAD 应声明支持 Range");
    MvcResult partial =
        mvc.perform(
                get(PREFIX + "/files/" + fid).session(c.session).header("Range", "bytes=0-15"))
            .andReturn();
    assertEquals(206, partial.getResponse().getStatus(), "Range 请求应返回 206");
    assertEquals(
        "bytes 0-15/" + bytes.length, partial.getResponse().getHeader("Content-Range"), "Content-Range 必须精确");
    assertEquals(16, partial.getResponse().getContentAsByteArray().length);
    assertArrayEquals(
        java.util.Arrays.copyOf(bytes, 16),
        partial.getResponse().getContentAsByteArray(),
        "分段内容应与源文件对应区间一致");
    MvcResult suffix =
        mvc.perform(
                get(PREFIX + "/files/" + fid)
                    .session(c.session)
                    .header("Range", "bytes=" + (bytes.length - 4) + "-"))
            .andReturn();
    assertEquals(206, suffix.getResponse().getStatus(), "开放式区间 bytes=n- 应返回尾部内容");
    assertEquals(4, suffix.getResponse().getContentAsByteArray().length);
    MvcResult unchanged =
        mvc.perform(
                get(PREFIX + "/files/" + fid).session(c.session).header("If-None-Match", etag))
            .andReturn();
    assertEquals(304, unchanged.getResponse().getStatus(), "ETag 命中应返回 304");
    assertEquals(0, unchanged.getResponse().getContentAsByteArray().length, "304 不应带响应体");
    MvcResult outOfRange =
        mvc.perform(
                get(PREFIX + "/files/" + fid)
                    .session(c.session)
                    .header("Range", "bytes=" + (bytes.length + 10) + "-"))
            .andReturn();
    assertEquals(416, outOfRange.getResponse().getStatus(), "区间越界应返回 416");
    assertEquals(
        "bytes */" + bytes.length,
        outOfRange.getResponse().getHeader("Content-Range"),
        "416 应给出完整长度");
    Client other = login("student2");
    call(other, "GET", "/files/" + fid, null, null, 404);
    job(c, write(c, "/qa/image-recognitions", obj("fileId", fid, "subjectId", MATH), 202), false);
    JsonNode conv = write(c, "/qa/conversations", obj("subjectId", MATH), 201);
    String cid = conv.path("id").asText();
    JsonNode accepted =
        write(
            c,
            "/qa/conversations/" + cid + "/messages",
            obj("subjectId", MATH, "text", "如何理解导数？", "requestId", id(), "contextVersion", 1),
            202);
    job(c, accepted, false);
    call(c, "GET", "/qa/conversations/" + cid + "/messages", null, null, 200);
    call(c, "GET", "/qa/messages/" + accepted.path("messageId").asText(), null, null, 200);
    call(
        c,
        "POST",
        "/qa/conversations/" + cid + "/messages",
        obj("subjectId", MATH, "text", "继续讲", "requestId", id(), "contextVersion", 1),
        id(),
        422);
    accepted =
        write(
            c,
            "/qa/conversations/" + cid + "/messages",
            obj("subjectId", MATH, "text", "请继续举例", "requestId", id(), "contextVersion", 2),
            202);
    String mid = accepted.path("messageId").asText();
    JsonNode msg = call(c, "GET", "/qa/messages/" + mid, null, null, 200);
    if (Set.of("queued", "running").contains(msg.path("status").asText())) {
      // Worker 可能在读取后推进版本；冲突时必须确认确有并发更新，不能把 409 当成取消成功。
      MvcResult cancelled = mvc.perform(post(PREFIX + "/qa/messages/" + mid + "/cancel")
          .session(c.session).header("X-CSRF-Token", c.csrf)
          .contentType(MediaType.APPLICATION_JSON).content(obj("version", msg.get("version")).toString()))
          .andReturn();
      JsonNode cancellation = parse(cancelled.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
      if (cancelled.getResponse().getStatus() == 409) {
        assertEquals("VERSION_CONFLICT", cancellation.path("code").asText());
        JsonNode updated = call(c, "GET", "/qa/messages/" + mid, null, null, 200);
        assertTrue(updated.path("version").asInt() > msg.path("version").asInt());
      } else {
        assertEquals(200, cancelled.getResponse().getStatus(), cancellation.toString());
        assertEquals("cancelled", cancellation.path("data").path("status").asText());
        assertEquals(msg.path("version").asInt() + 1, cancellation.path("data").path("version").asInt());
      }
    }
    call(c, "DELETE", "/files/" + fid, null, null, 204);
  }

  /**
   * 验证同一轮提问与回复的数据库时间戳并列时仍按“先问后答”返回，避免由随机 ID 决定显示顺序。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(18)
  void qaMessagesKeepQuestionBeforeAnswerWhenCreatedAtTies() throws Exception {
    Client c = login("student");
    String cid = write(c, "/qa/conversations", obj("subjectId", MATH), 201).path("id").asText();
    String createdAt = "2026-01-01T00:00:00Z";
    // 让 assistant 的数据库 ID 排在 user 之前，模拟旧 SQL 在同一秒内按 ID 打乱顺序时的最坏情况。
    String userId = "f" + id().substring(1);
    String assistantId = "0" + id().substring(1);
    db.create(
        "qa_messages",
        userId,
        USER,
        obj(
            "id", userId, "conversationId", cid, "role", "user", "inputText", "先问",
            "status", "completed", "guidance", null, "contextVersion", 1, "version", 1,
            "createdAt", createdAt));
    db.create(
        "qa_messages",
        assistantId,
        USER,
        obj(
            "id", assistantId, "conversationId", cid, "role", "assistant", "inputText", "先问",
            "status", "completed", "guidance", null, "contextVersion", 1, "version", 1,
            "createdAt", createdAt));
    verificationJdbc.update(
        "UPDATE qa_messages SET created_at = CURRENT_TIMESTAMP WHERE id IN (?, ?)",
        userId,
        assistantId);
    JsonNode page =
        call(
            c,
            "GET",
            "/qa/conversations/" + cid + "/messages?page=1&pageSize=50",
            null,
            null,
            200);
    assertEquals(2, page.path("items").size(), page.toString());
    assertEquals("user", page.path("items").get(0).path("role").asText(), "同一秒内必须先返回提问：" + page);
    assertEquals("assistant", page.path("items").get(1).path("role").asText(), page.toString());
  }

  /**
   * 验证面试流程可推进，评分服务不可用时返回明确状态。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(10)
  void interviewAndUnavailableScoring() throws Exception { // 验证面试流程可推进，评分服务不可用时返回明确状态。
    Client c = login("student");
    JsonNode i =
        write(
            c,
            "/interviews",
            obj(
                "programId",
                PROGRAM,
                "mode",
                "english",
                "language",
                "en-US",
                "duration",
                300,
                "consent",
                true),
            201);
    assertEquals("en-US", i.path("language").asText());
    String iid = i.path("id").asText();
    job(
        c,
        write(
            c,
            "/interviews/" + iid + "/turns",
            obj("text", "I study software engineering.", "requestId", id()),
            202),
        false);
    job(
        c,
        write(c, "/interviews/" + iid + "/finish", obj("version", i.get("version")), 202),
        false);
    JsonNode report = call(c, "GET", "/interviews/" + iid + "/result", null, null, 200);
    assertEquals("failed_retryable", report.path("status").asText());
    assertTrue(report.path("summary").isNull());
    job(
        c,
        write(
            c,
            "/interviews/self-introduction-reviews",
            obj("content", "我学习软件工程。", "language", "zh-CN", "programId", PROGRAM),
            202),
        false);
    call(c, "GET", "/interviews/guidance?type=etiquette&programId=" + PROGRAM, null, null, 200);
  }

  /**
   * 验证学习区间重叠统计、周报和无样本比例按约定处理。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(11)
  void analyticsOverlapWeeklyReportAndNoZeroSampleRate() throws Exception { // 验证学习区间重叠统计、周报和无样本比例按约定处理。
    Client c = login("student");
    Instant end = Instant.now().minusSeconds(60), start = end.minusSeconds(1800);
    String event = id();
    JsonNode body =
        obj(
            "eventId",
            event,
            "type",
            "reading",
            "startAt",
            start.toString(),
            "endAt",
            end.toString(),
            "taskId",
            null,
            "focusSelfReport",
            0.8);
    JsonNode first = write(c, "/analytics/study-events", body, 201);
    assertEquals(30, first.path("effectiveMinutes").asDouble(), 0.001);
    ObjectNode overlap = (ObjectNode) body.deepCopy();
    overlap.put("eventId", id());
    assertEquals(
        0, write(c, "/analytics/study-events", overlap, 201).path("effectiveMinutes").asDouble());
    JsonNode board =
        call(
            c,
            "GET",
            "/analytics/dashboard?from=" + today() + "&to=" + today() + "&timezone=Asia%2FShanghai",
            null,
            null,
            200);
    assertEquals(30, board.path("studyMinutes").asDouble(), 0.001);
    call(
        c,
        "GET",
        "/analytics/weakness-radar?subjectId=" + MATH + "&from=" + today() + "&to=" + today(),
        null,
        null,
        200);
    LocalDate monday = today().with(DayOfWeek.MONDAY);
    call(
        c,
        "GET",
        "/analytics/weekly-reports?weekStart=" + monday + "&timezone=Asia%2FShanghai",
        null,
        null,
        200);
    Client empty = login("student2");
    JsonNode blank =
        call(
            empty,
            "GET",
            "/analytics/dashboard?from=" + today() + "&to=" + today() + "&timezone=Asia%2FShanghai",
            null,
            null,
            200);
    assertTrue(blank.path("correctRate").isNull());
    assertTrue(blank.path("focus").isNull());
  }

  /**
   * 验证通知关注、版本、提醒和事件订阅保持一致。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(12)
  void newsFollowVersionsNotificationAndEventStream() throws Exception { // 验证通知关注、版本、提醒和事件订阅保持一致。
    Client c = login("student");
    JsonNode notices = call(c, "GET", "/news/notices?year=2027", null, null, 200);
    String nid = notices.path("items").path(0).path("id").asText();
    call(c, "GET", "/news/notices/" + nid + "/changes?fromVersion=1&toVersion=1", null, null, 200);
    JsonNode follows = call(c, "GET", "/news/follows", null, null, 200);
    ObjectNode change = (ObjectNode) follows.deepCopy();
    change.set("programIds", arr(PROGRAM));
    call(c, "PUT", "/news/follows", change, null, 200);
    call(c, "PUT", "/news/follows", change, null, 409);
    JsonNode milestones = call(c, "GET", "/news/milestones?year=2027", null, null, 200);
    for (JsonNode m : milestones.path("items")) {
      assertFalse(m.path("verified").asBoolean());
      assertTrue(m.path("startsAt").isNull());
    }
    JsonNode notifications = call(c, "GET", "/news/notifications?unreadOnly=true", null, null, 200);
    assertTrue(notifications.path("total").asInt() > 0);
    JsonNode n = notifications.path("items").path(0);
    call(
        c,
        "POST",
        "/news/notifications/" + n.path("id").asText() + "/read",
        obj("version", n.get("version")),
        null,
        200);
    MvcResult result =
        mvc.perform(get(PREFIX + "/events").session(c.session).header("Last-Event-ID", "1"))
            .andReturn();
    assertTrue(result.getRequest().isAsyncStarted());
    assertEquals(200, result.getResponse().getStatus());
  }

  /**
   * 验证并发重复创建请求只产生一个业务会话。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(13)
  void concurrentIdempotentCreationCreatesOnlyOneSession() throws Exception { // 验证并发重复创建请求只产生一个业务会话。
    Client a = login("student"), b = login("student");
    String key = id();
    JsonNode request =
        obj("type", "daily", "subjectId", MATH, "knowledgeId", null, "difficulty", "medium");
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch gate = new CountDownLatch(1);
    try {
      Future<JsonNode> one =
          executor.submit(
              () -> {
                gate.await();
                return call(a, "POST", "/practice/sessions", request, key, 201);
              });
      Future<JsonNode> two =
          executor.submit(
              () -> {
                gate.await();
                return call(b, "POST", "/practice/sessions", request, key, 201);
              });
      gate.countDown();
      assertEquals(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS));
      assertEquals(
          1,
          verificationJdbc
              .queryForObject(
                  "SELECT COUNT(*) FROM idempotency_records WHERE user_id=? AND"
                      + " operation_id='op043' AND idem_key=?",
                  Integer.class,
                  USER,
                  key));
    } finally {
      executor.shutdownNow();
    }
  }

  /**
   * 验证已取消答疑不能被迟到的模型结果改成完成。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(14)
  void cancelledQaCannotPublishLateCompletedResult() throws Exception { // 验证已取消答疑不能被迟到的模型结果改成完成。
    Client c = login("student");
    new org.springframework.transaction.support.TransactionTemplate(transactionManager)
        .executeWithoutResult(
            tx -> {
              try {
                JsonNode conversation = write(c, "/qa/conversations", obj("subjectId", MATH), 201);
                JsonNode accepted =
                    write(
                        c,
                        "/qa/conversations/" + conversation.path("id").asText() + "/messages",
                        obj(
                            "subjectId",
                            MATH,
                            "text",
                            "请讲解导数",
                            "requestId",
                            id(),
                            "contextVersion",
                            1),
                        202);
                String message = accepted.path("messageId").asText();
                JsonNode cancelled =
                    call(
                        c,
                        "POST",
                        "/qa/messages/" + message + "/cancel",
                        obj("version", 1),
                        null,
                        200);
                assertEquals("cancelled", cancelled.path("status").asText());
                JsonNode j =
                    call(c, "GET", "/jobs/" + accepted.path("jobId").asText(), null, null, 200);
                assertEquals("cancelled", j.path("status").asText());
                assertTrue(j.path("result").isNull());
              } catch (Exception e) {
                throw new RuntimeException(e);
              }
            });
  }

  /**
   * 验证浏览器关闭后服务端仍会按截止时间关闭考试。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(15)
  void serverDeadlineClosesExamWithoutBrowser() throws Exception { // 验证浏览器关闭后服务端仍会按截止时间关闭考试。
    Client c = login("student");
    JsonNode session =
        write(c, "/mock-exams/sessions", obj("paperVersionId", PV, "requestId", id()), 201);
    String sid = session.path("id").asText();
    ObjectNode stored = db.get("exam_sessions", sid, USER);
    stored.put("deadlineAt", Instant.now().minusSeconds(1).toString());
    db.replace("exam_sessions", sid, USER, stored);
    deadlineService.closeExpired();
    JsonNode expired = call(c, "GET", "/mock-exams/sessions/" + sid, null, null, 200);
    assertEquals("submitted", expired.path("status").asText());
    JsonNode jobData = db.get("exam_submissions", sid, USER);
    job(c, jobData, true);
  }

  /**
   * 验证上传用途、实际文件头和大小限制都参与校验。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(16)
  void multipartPurposeMagicAndSizeAreValidated() throws Exception { // 验证上传用途、实际文件头和大小限制都参与校验。
    Client c = login("student");
    MockMultipartFile fake =
        new MockMultipartFile("file", "fake.png", "image/png", "not a png document".getBytes());
    MvcResult rejected =
        mvc.perform(
                multipart(PREFIX + "/files")
                    .file(fake)
                    .param("purpose", "qaImage")
                    .session(c.session)
                    .header("X-CSRF-Token", c.csrf))
            .andReturn();
    assertEquals(422, rejected.getResponse().getStatus());
    byte[] tooLarge = new byte[10485761];
    MockMultipartFile large = new MockMultipartFile("file", "large.png", "image/png", tooLarge);
    MvcResult over =
        mvc.perform(
                multipart(PREFIX + "/files")
                    .file(large)
                    .param("purpose", "qaImage")
                    .session(c.session)
                    .header("X-CSRF-Token", c.csrf))
            .andReturn();
    assertEquals(422, over.getResponse().getStatus());
  }

  /**
   * 验证WAV 时长、上传用途及下载归属按约定处理。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(17)
  void wavDurationPurposeUploadAndDownload() throws Exception { // 验证WAV 时长、上传用途及下载归属按约定处理。
    Client c = login("student");
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    byte[] pcm = new byte[16000];
    javax.sound.sampled.AudioFormat format =
        new javax.sound.sampled.AudioFormat(8000, 16, 1, true, false);
    javax.sound.sampled.AudioInputStream stream =
        new javax.sound.sampled.AudioInputStream(
            new java.io.ByteArrayInputStream(pcm), format, 8000);
    javax.sound.sampled.AudioSystem.write(
        stream, javax.sound.sampled.AudioFileFormat.Type.WAVE, bytes);
    MockMultipartFile file =
        new MockMultipartFile("file", "sample.wav", "audio/wav", bytes.toByteArray());
    MvcResult r =
        mvc.perform(
                multipart(PREFIX + "/files")
                    .file(file)
                    .param("purpose", "interviewAudio")
                    .session(c.session)
                    .header("X-CSRF-Token", c.csrf))
            .andReturn();
    assertEquals(201, r.getResponse().getStatus());
    JsonNode f = parse(r.getResponse().getContentAsString()).get("data");
    assertEquals(1, f.path("durationSeconds").asDouble(), 0.001);
    MvcResult download =
        mvc.perform(get(PREFIX + "/files/" + f.path("id").asText()).session(c.session)).andReturn();
    assertArrayEquals(bytes.toByteArray(), download.getResponse().getContentAsByteArray());
    call(c, "DELETE", "/files/" + f.path("id").asText(), null, null, 204);
  }

  /**
   * 汇总或保存测试验证结果，供交付记录检查使用。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(20)
  void recommendationAndPreferenceContractsKeepStudentOwnership() throws Exception { // 汇总或保存测试验证结果，供交付记录检查使用。
    Client student = login("student2");
    String query = "?subjectId=30000000-0000-4000-8000-000000000003"
        + "&knowledgeId=92000000-0000-4000-8000-000000000001&kind=singleChoice";
    JsonNode status = call(student, "GET", "/practice/recommendations/status" + query, null, null, 200);
    assertTrue(status.path("ready").asBoolean());
    assertTrue(status.path("attemptId").isNull());
    JsonNode batch = call(student, "GET", "/practice/recommendations" + query, null, null, 200);
    assertFalse(batch.path("items").isEmpty());
    assertTrue(batch.path("items").size() <= 3);
    String batchId = batch.path("recommendationId").asText();
    JsonNode event = call(student, "POST", "/practice/recommendations/" + batchId + "/events",
        obj("eventType", "click"), null, 200);
    assertTrue(event.path("recorded").asBoolean());
    JsonNode session = call(student, "POST", "/practice/recommendations/" + batchId + "/start",
        null, null, 200);
    assertEquals(batchId, session.path("recommendationId").asText());
    assertFalse(session.toString().contains("correctAnswer"));
    String preferencePath = "/practice/questions/" + session.path("questions").path(0).path("versionId").asText()
        + "/preferences";
    JsonNode preference = call(student, "PUT", preferencePath, obj("action", "liked", "value", true), null, 200);
    contract.validate(contract.schema("QuestionPreferences"), preference, 500);
    assertTrue(call(student, "GET", preferencePath, null, null, 200).path("liked").asBoolean());
    Client other = login("student");
    assertFalse(call(other, "GET", preferencePath, null, null, 200).path("liked").asBoolean());
    call(other, "POST", "/practice/recommendations/" + batchId + "/start", null, null, 404);
    call(student, "PUT", preferencePath, obj("action", "liked", "value", "yes"), null, 422);
  }

  @Test
  void searchedQuestionStartsExactSingleQuestionAndUsesExistingScoring() throws Exception {
    Client student=login("student");
    ObjectNode stored=db.list("questions","public").stream()
        .filter(item->item.path("question").path("kind").asText().equals("singleChoice"))
        .findFirst().orElseThrow().deepCopy();
    String recordId=UUID.randomUUID().toString(),versionId=UUID.randomUUID().toString();
    ObjectNode selected=(ObjectNode)stored.path("question");
    selected.put("id",UUID.randomUUID().toString());selected.put("versionId",versionId);
    stored.put("id",recordId);stored.put("published",true);
    db.create("questions",recordId,"public",stored);
    ObjectNode input=obj("type","daily","subjectId",selected.path("subjectId"),"knowledgeId",null,
        "difficulty",selected.path("difficultyGrade").isTextual()?selected.path("difficultyGrade"):selected.path("difficulty"),"questionId",recordId);
    String key=UUID.randomUUID().toString();
    JsonNode session=call(student,"POST","/practice/sessions",input,key,201);
    assertEquals(1,session.path("questions").size());
    assertEquals(versionId,session.path("questions").get(0).path("versionId").asText());
    assertFalse(session.toString().contains("correctAnswer"));
    assertEquals(session,call(student,"POST","/practice/sessions",input,key,201));
    String sessionPath="/practice/sessions/"+session.path("id").asText();
    assertEquals(1,call(student,"GET",sessionPath,null,null,200).path("questions").size());
    call(login("student2"),"GET",sessionPath,null,null,404);
    String wrongOption=java.util.stream.StreamSupport.stream(selected.path("options").spliterator(),false)
        .map(option->option.path("id").asText()).filter(option->!option.equals(stored.path("correctAnswer").path("optionId").asText())).findFirst().orElseThrow();
    String wrongRequest=UUID.randomUUID().toString();
    JsonNode wrong=call(student,"POST",sessionPath+"/attempts",obj("questionVersionId",versionId,
        "answer",obj("kind","singleChoice","optionId",wrongOption),"requestId",wrongRequest),wrongRequest,201);
    assertFalse(wrong.path("correct").asBoolean());assertTrue(wrong.path("wrongItemId").isTextual());
    String correctRequest=UUID.randomUUID().toString();
    JsonNode result=call(student,"POST",sessionPath+"/attempts",obj("questionVersionId",versionId,
        "answer",stored.path("correctAnswer"),"requestId",correctRequest),correctRequest,201);
    assertTrue(result.path("correct").asBoolean());
    ObjectNode invalid=input.deepCopy();invalid.put("subjectId",UUID.randomUUID().toString());
    call(student,"POST","/practice/sessions",invalid,UUID.randomUUID().toString(),404);
    db.update("questions",recordId,"public",stored.deepCopy().put("published",false),db.version("questions",recordId,"public"));
    call(student,"POST","/practice/sessions",input,UUID.randomUUID().toString(),422);
    String privateId=UUID.randomUUID().toString();db.create("questions",privateId,"private",stored);
    call(student,"POST","/practice/sessions",input.deepCopy().put("questionId",privateId),UUID.randomUUID().toString(),404);
  }

  /**
   * 构造原始字节分片上传请求，返回解析后的响应正文。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param uploadId 上传会话标识
   * @param index 分片序号
   * @param chunk 分片字节
   * @param expected 期望的 HTTP 状态码
   * @return 响应正文；204 时返回空节点
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode putPart(Client c, String uploadId, int index, byte[] chunk, int expected)
      throws Exception { // 上传一个分片并解析响应。
    MockHttpServletRequestBuilder b =
        put(java.net.URI.create(PREFIX + "/files/uploads/" + uploadId + "/parts/" + index));
    b.with(request -> {
      request.setRemoteAddr(c.source);
      return request;
    });
    if (c.session != null) b.session(c.session);
    if (c.csrf != null) b.header("X-CSRF-Token", c.csrf);
    b.contentType(MediaType.APPLICATION_OCTET_STREAM).content(chunk);
    MvcResult result = mvc.perform(b).andReturn();
    c.session = (MockHttpSession) result.getRequest().getSession(false);
    int status = result.getResponse().getStatus();
    String raw = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    assertEquals(expected, status, raw);
    return expected == 204 ? com.fasterxml.jackson.databind.node.NullNode.instance : parse(raw);
  }

  /**
   * 分片上传全流程：建会话、乱序传片、断点查询、缺片拒绝合并、合并校验、下载比对、秒传与归属隔离。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  @Order(21)
  void chunkedUploadMergesPartsResumesAndReusesDigest() throws Exception {
    Client student = login("student");
    int chunk = 1048576;
    int size = chunk * 2 + 4096;
    byte[] payload = new byte[size];
    new Random(20261215L).nextBytes(payload);
    String sha =
        HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(payload));

    JsonNode created =
        call(
            student,
            "POST",
            "/files/uploads",
            obj(
                "fileName",
                "分片测试.bin",
                "mimeType",
                "application/octet-stream",
                "sizeBytes",
                size,
                "purpose",
                "attachment",
                "sha256",
                sha,
                "chunkSize",
                chunk),
            null,
            201);
    contract.validate(contract.schema("UploadSession"), created, 500);
    String uploadId = created.path("id").asText();
    assertEquals(3, created.path("totalParts").asInt());
    assertEquals("open", created.path("status").asText());
    assertEquals(0, created.path("receivedParts").size());
    assertTrue(created.path("fileId").isNull());

    JsonNode first = putPart(student, uploadId, 0, Arrays.copyOfRange(payload, 0, chunk), 200);
    contract.validate(contract.schema("UploadPartAck"), first.get("data"), 500);
    assertEquals(1, first.path("data").path("receivedParts").size());
    assertEquals(2, first.path("data").path("missingParts").size());

    // 断点续传：重新查询只剩第 0 片；乱序上传最后一片也应被接受。
    JsonNode resumed = call(student, "GET", "/files/uploads/" + uploadId, null, null, 200);
    assertEquals(1, resumed.path("receivedParts").size());
    assertEquals(0, resumed.path("receivedParts").path(0).asInt());
    putPart(student, uploadId, 2, Arrays.copyOfRange(payload, chunk * 2, size), 200);
    call(student, "POST", "/files/uploads/" + uploadId + "/complete", null, null, 409);

    putPart(student, uploadId, 1, Arrays.copyOfRange(payload, chunk, chunk * 2), 200);
    JsonNode merged =
        call(student, "POST", "/files/uploads/" + uploadId + "/complete", null, null, 201);
    contract.validate(contract.schema("ChunkedFile"), merged, 500);
    String fileId = merged.path("id").asText();
    assertEquals(size, merged.path("sizeBytes").asLong());
    assertEquals(sha, merged.path("sha256").asText());
    assertEquals("分片测试.bin", merged.path("originalName").asText());
    assertEquals("attachment", merged.path("purpose").asText());

    MvcResult download =
        mvc.perform(get(PREFIX + "/files/" + fileId).session(student.session)).andReturn();
    assertEquals(200, download.getResponse().getStatus());
    assertArrayEquals(payload, download.getResponse().getContentAsByteArray());

    // 合并后会话可重复查询，且不再返回分片位图。
    JsonNode done = call(student, "GET", "/files/uploads/" + uploadId, null, null, 200);
    assertEquals("completed", done.path("status").asText());
    assertEquals(fileId, done.path("fileId").asText());
    assertEquals(0, done.path("receivedParts").size());

    // 秒传：同摘要、同大小、同用途直接给出已完成会话。
    JsonNode instant =
        call(
            student,
            "POST",
            "/files/uploads",
            obj(
                "fileName",
                "分片测试.bin",
                "mimeType",
                "application/octet-stream",
                "sizeBytes",
                size,
                "purpose",
                "attachment",
                "sha256",
                sha),
            null,
            201);
    assertEquals("completed", instant.path("status").asText());
    assertEquals(fileId, instant.path("fileId").asText());

    // 分片长度必须严格等于约定值。
    JsonNode strict =
        call(
            student,
            "POST",
            "/files/uploads",
            obj(
                "fileName",
                "短分片.bin",
                "mimeType",
                "application/octet-stream",
                "sizeBytes",
                chunk * 2,
                "purpose",
                "attachment",
                "chunkSize",
                chunk),
            null,
            201);
    putPart(student, strict.path("id").asText(), 0, new byte[100], 422);
    call(student, "DELETE", "/files/uploads/" + strict.path("id").asText(), null, null, 204);

    // 归属隔离：其他学生既看不到会话，也不能往里传片。
    Client stranger = login("student2");
    call(stranger, "GET", "/files/uploads/" + uploadId, null, null, 404);
    putPart(stranger, uploadId, 0, Arrays.copyOfRange(payload, 0, chunk), 404);

    call(student, "DELETE", "/files/uploads/" + uploadId, null, null, 204);
    call(student, "GET", "/files/uploads/" + uploadId, null, null, 404);
    call(student, "DELETE", "/files/" + fileId, null, null, 204);
  }

  @AfterAll
  static void report() throws Exception { // 汇总并输出后端契约测试报告。
    Files.createDirectories(Path.of("target/verification"));
    Files.writeString(Path.of("target/verification/backend-http-cases.json"), LOG.toPrettyString());
  }
}
