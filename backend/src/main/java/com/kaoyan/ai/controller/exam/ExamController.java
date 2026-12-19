/**
 * 文件说明：模拟考试的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 */
package com.kaoyan.ai.controller.exam;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 模拟考试的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/mock-exams/papers}；{@code POST /api/v1/mock-exams/sessions}；{@code GET /api/v1/mock-exams/sessions/{id}}；{@code PUT /api/v1/mock-exams/sessions/{id}/answers/{qid}}；{@code POST /api/v1/mock-exams/sessions/{id}/submit}；{@code GET /api/v1/mock-exams/sessions/{id}/result}；{@code GET /api/v1/mock-exams/papers/{id}/ranking}；{@code POST /api/v1/mock-exams/estimates}；{@code GET /api/v1/mock-exams/papers/{id}/attempts}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}。</p>
 */
@RestController
public class ExamController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;

  /**
   * 创建ExamController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public ExamController(ApiExecutor api, FileService files, EventService events) { // 初始化ExamController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
  }

  /**
   * 分页查询模考试卷；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/mock-exams/papers}；操作标识：{@code op057}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：query subject（必填）：固定枚举；区分大小写；query examType（必填）：文本；query year（可选）：year；query page（可选）：page；query pageSize（可选）：pageSize。</p>
   * <p>响应约定：200 分页查询模考试卷成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/mock-exams/papers")
  public ResponseEntity<?> op057(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 分页查询模考试卷。
    return api.execute("op057", paths, body, request);
  }

  /**
   * 开始模考；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/mock-exams/sessions}；操作标识：{@code op058}。</p>
   * <p>契约说明：requestId=Idempotency-Key；服务端冻结试卷版本、开始时间和截止时间；题目无答案。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ExamStartInput。</p>
   * <p>响应约定：201 开始模考成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/mock-exams/sessions")
  public ResponseEntity<?> op058(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 开始模考。
    return api.execute("op058", paths, body, request);
  }

  /**
   * 恢复本人模考会话与已存答案；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/mock-exams/sessions/{id}}；操作标识：{@code op059}。</p>
   * <p>契约说明：对原有自动保存功能补齐只读恢复接口，不增加业务模块；截止时间由服务端决定。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料。</p>
   * <p>响应约定：200 恢复本人模考会话与已存答案成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/mock-exams/sessions/{id}")
  public ResponseEntity<?> op059(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 恢复本人模考会话与已存答案。
    return api.execute("op059", paths, body, request);
  }

  /**
   * 自动保存单题答案；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code PUT /api/v1/mock-exams/sessions/{id}/answers/{qid}}；操作标识：{@code op060}。</p>
   * <p>契约说明：qid 是试题 id；version 是该题答案版本，首次为0；requestId=Idempotency-Key；服务端时间&gt;=deadlineAt 或已交卷返回409 EXAM_CLOSED。成功同时递增会话版本。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；path qid（必填）：资源 UUID；必须属于当前会话用户或公开资料；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ExamAnswerInput。</p>
   * <p>响应约定：200 自动保存单题答案成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PutMapping("/api/v1/mock-exams/sessions/{id}/answers/{qid}")
  public ResponseEntity<?> op060(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 自动保存单题答案。
    return api.execute("op060", paths, body, request);
  }

  /**
   * 交卷并异步评分；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/mock-exams/sessions/{id}/submit}；操作标识：{@code op061}。</p>
   * <p>契约说明：version 为会话版本；手动/自动交卷只产生一份提交。已自动提交再手动提交返回已有提交，不改变作答。评分失败不撤销提交。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ExamSubmitInput。</p>
   * <p>响应约定：202 交卷并异步评分成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/mock-exams/sessions/{id}/submit")
  public ResponseEntity<?> op061(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 交卷并异步评分。
    return api.execute("op061", paths, body, request);
  }

  /**
   * 查询模考成绩与评分状态；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/mock-exams/sessions/{id}/result}；操作标识：{@code op062}。</p>
   * <p>契约说明：评分完成前 totalScore=null；客观成绩可先返回。未交卷409 INVALID_STATE；已交卷立即可查状态。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料。</p>
   * <p>响应约定：200 查询模考成绩与评分状态成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/mock-exams/sessions/{id}/result")
  public ResponseEntity<?> op062(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 查询模考成绩与评分状态。
    return api.execute("op062", paths, body, request);
  }

  /**
   * 查询同试卷版本匿名排名；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/mock-exams/papers/{id}/ranking}；操作标识：{@code op063}。</p>
   * <p>契约说明：id 是试卷 id；只比较同一版本已完成有效成绩；同分按提交时间再会话UUID稳定排序。不得返回姓名或用户ID。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；query paperVersionId（必填）：公开资源 UUID；禁止数字 ID；query page（可选）：page；query pageSize（可选）：pageSize。</p>
   * <p>响应约定：200 查询同试卷版本匿名排名成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/mock-exams/papers/{id}/ranking")
  public ResponseEntity<?> op063(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 查询同试卷版本匿名排名。
    return api.execute("op063", paths, body, request);
  }

  /**
   * 考前估分与冲刺策略；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/mock-exams/estimates}；操作标识：{@code op064}。</p>
   * <p>契约说明：只接受本人已完成评分快照；结果 kind=scoreEstimate。估分区间不是实际考试结果。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ScoreEstimateInput。</p>
   * <p>响应约定：202 考前估分与冲刺策略成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/mock-exams/estimates")
  public ResponseEntity<?> op064(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 考前估分与冲刺策略。
    return api.execute("op064", paths, body, request);
  }

  /**
   * 分页查询本人本试卷的历史作答记录；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/mock-exams/papers/{id}/attempts}；操作标识：{@code op148}。</p>
   * <p>契约说明：仅返回当前用户已交卷且已写入成绩记录的尝试，按交卷时间倒序。</p>
   * <p>请求参数：path id（必填）；query paperVersionId（必填）；query page（可选）；query pageSize（可选）。</p>
   * <p>响应约定：200 查询历史作答记录成功。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/mock-exams/papers/{id}/attempts")
  public ResponseEntity<?> op148(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 分页查询本人本试卷的历史作答记录。
    return api.execute("op148", paths, body, request);
  }
}
