/**
 * 文件说明：学习统计与知识追踪的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 */
package com.kaoyan.ai.controller.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 学习统计与知识追踪的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code POST /api/v1/analytics/study-events}；{@code GET /api/v1/analytics/dashboard}；{@code GET /api/v1/analytics/weakness-radar}；{@code GET /api/v1/analytics/weekly-reports}；{@code GET /api/v1/analytics/mastery-estimates}；{@code GET /api/v1/analytics/recommendations}；{@code GET /api/v1/analytics/training-sequence}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}。</p>
 */
@RestController
public class AnalyticsController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;

  /**
   * 创建AnalyticsController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public AnalyticsController(ApiExecutor api, FileService files, EventService events) { // 初始化AnalyticsController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
  }

  /**
   * 记录学习事实；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/analytics/study-events}；操作标识：{@code op071}。</p>
   * <p>契约说明：eventId=Idempotency-Key；startAt&lt;endAt&lt;=服务器当前时间，单条不超24小时；taskId需本人；聚合去除重叠区间，focusSelfReport为空时不伪造专注度。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 StudyEvent。</p>
   * <p>响应约定：201 记录学习事实成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/analytics/study-events")
  public ResponseEntity<?> op071(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 记录学习事实。
    return api.execute("op071", paths, body, request);
  }

  /**
   * 学习数据总览与曲线；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/dashboard}；操作标识：{@code op072}。</p>
   * <p>契约说明：闭区间本地日期；from&lt;=to，最多366天；时长为去重有效分钟；无作答correctRate=null，无专注样本focus=null。</p>
   * <p>请求参数：query from（必填）：YYYY-MM-DD，用户本地日期；query to（必填）：YYYY-MM-DD，用户本地日期；query subjectId（可选）：公开资源 UUID；禁止数字 ID；query timezone（必填）：v1 固定中国标准时间；UTC 时间戳仍以 Z 结尾。</p>
   * <p>响应约定：200 学习数据总览与曲线成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/dashboard")
  public ResponseEntity<?> op072(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 学习数据总览与曲线。
    return api.execute("op072", paths, body, request);
  }

  /**
   * 薄弱知识点雷达；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/weakness-radar}；操作标识：{@code op073}。</p>
   * <p>契约说明：from&lt;=to且不超过366天；零样本掌握度 null。</p>
   * <p>请求参数：query subjectId（必填）：公开资源 UUID；禁止数字 ID；query from（必填）：YYYY-MM-DD，用户本地日期；query to（必填）：YYYY-MM-DD，用户本地日期。</p>
   * <p>响应约定：200 薄弱知识点雷达成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/weakness-radar")
  public ResponseEntity<?> op073(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 薄弱知识点雷达。
    return api.execute("op073", paths, body, request);
  }

  /**
   * 本人学习周报；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/weekly-reports}；操作标识：{@code op074}。</p>
   * <p>契约说明：weekStart 必须是周一；未到生成时机返回 pending，不因GET新建生成任务。</p>
   * <p>请求参数：query weekStart（必填）：YYYY-MM-DD，用户本地日期；query timezone（必填）：v1 固定中国标准时间；UTC 时间戳仍以 Z 结尾。</p>
   * <p>响应约定：200 本人学习周报成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/weekly-reports")
  public ResponseEntity<?> op074(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 本人学习周报。
    return api.execute("op074", paths, body, request);
  }

  /**
   * 知识点掌握度估计；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/mastery-estimates}；操作标识：{@code op139}。</p>
   * <p>契约说明：返回本人学习数据的推理或降级结果。</p>
   * <p>请求参数：query subjectId（必填）：科目 ID。</p>
   * <p>响应约定：200 知识点掌握度估计成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/mastery-estimates")
  public ResponseEntity<?> masteryEstimates(HttpServletRequest request) { // 知识点掌握度估计。
    return api.execute("op139", Map.of(), null, request);
  }

  /**
   * 推荐练习与依据；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/recommendations}；操作标识：{@code op140}。</p>
   * <p>契约说明：返回当前用户推荐，适配推理服务的 questionId/rank/ucbScore/confidence；中文理由保持既有 reason.message 结构。服务不可用时返回规则结果。</p>
   * <p>请求参数：query subjectId（必填）：科目 ID。</p>
   * <p>响应约定：200 推荐练习查询成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/recommendations")
  public ResponseEntity<?> recommendations(HttpServletRequest request) { // 推荐练习与依据。
    return api.execute("op140", Map.of(), null, request);
  }

  /**
   * 导出本人训练序列；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/training-sequence}；操作标识：{@code op141}。</p>
   * <p>契约说明：固定 asOf 翻页，含完成评分的模考。客户端可用 correct 非空作为训练标签筛选条件。</p>
   * <p>请求参数：query subjectId（可选）：可选科目 ID；query page（可选）：页码，从 1 开始；query pageSize（可选）：每页记录数，默认 20；query asOf（可选）：UTC 批次截止时间，后续页复用首页返回的值。</p>
   * <p>响应约定：200 训练序列导出成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/training-sequence")
  public ResponseEntity<?> trainingSequence(HttpServletRequest request) { // 导出本人训练序列。
    return api.execute("op141", Map.of(), null, request);
  }

  /**
   * 列出可分析的科目；由统一执行器完成契约校验与响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/analytics/subjects}；操作标识：{@code op149}。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/analytics/subjects")
  public ResponseEntity<?> subjects(HttpServletRequest request) { // 可分析的科目列表。
    return api.execute("op149", Map.of(), null, request);
  }
}
