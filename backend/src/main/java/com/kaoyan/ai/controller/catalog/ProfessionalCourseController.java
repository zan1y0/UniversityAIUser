/**
 * 文件说明：专业课程学习的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 */
package com.kaoyan.ai.controller.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 专业课程学习的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/professional-courses/subjects}；{@code GET /api/v1/professional-courses/knowledge}；{@code POST /api/v1/professional-courses/book-explanations}；{@code GET /api/v1/professional-courses/past-questions}；{@code POST /api/v1/professional-courses/explanations}；{@code POST /api/v1/professional-courses/predictions}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}。</p>
 */
// 【答辩】专业课接口入口：op031 学科/参考书、op032 知识树、op034 历年真题、op035 真题讲解；op033/op036 后端已实现。
@RestController
public class ProfessionalCourseController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;

  /**
   * 创建ProfessionalCourseController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public ProfessionalCourseController(ApiExecutor api, FileService files, EventService events) { // 初始化ProfessionalCourseController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
  }

  /**
   * 获取专业课学科配置；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/professional-courses/subjects}；操作标识：{@code op031}。</p>
   * <p>契约说明：按专业类别读取共享知识体系，不按学校或招生年份筛选。</p>
   * <p>请求参数：query discipline（必填）；旧 programId、year 为可选兼容参数。</p>
   * <p>响应约定：200 获取专业课学科配置成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/professional-courses/subjects")
  public ResponseEntity<?> op031(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取专业课学科配置。
    return api.execute("op031", paths, body, request);
  }

  /**
   * 专业课知识体系；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/professional-courses/knowledge}；操作标识：{@code op032}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：query subjectId（必填）：公开资源 UUID；禁止数字 ID；query bookEdition（必填）：文本。</p>
   * <p>响应约定：200 专业课知识体系成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/professional-courses/knowledge")
  public ResponseEntity<?> op032(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 专业课知识体系。
    return api.execute("op032", paths, body, request);
  }

  /**
   * 参考书章节讲解；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/professional-courses/book-explanations}；操作标识：{@code op033}。</p>
   * <p>契约说明：结果 kind=explanation；严格绑定授权参考书版本。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 BookExplanationInput。</p>
   * <p>响应约定：202 参考书章节讲解成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/professional-courses/book-explanations")
  public ResponseEntity<?> op033(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 参考书章节讲解。
    return api.execute("op033", paths, body, request);
  }

  /**
   * 专业课历年真题；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/professional-courses/past-questions}；操作标识：{@code op034}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：query subjectId（必填）：公开资源 UUID；禁止数字 ID；query year（可选）：year；query knowledgeId（可选）：公开资源 UUID；禁止数字 ID；query page（可选）：page；query pageSize（可选）：pageSize。</p>
   * <p>响应约定：200 专业课历年真题成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/professional-courses/past-questions")
  public ResponseEntity<?> op034(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 专业课历年真题。
    return api.execute("op034", paths, body, request);
  }

  /**
   * 专业课真题分层讲解；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/professional-courses/explanations}；操作标识：{@code op035}。</p>
   * <p>契约说明：结果 kind=explanation。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ProfessionalExplanationInput。</p>
   * <p>响应约定：202 专业课真题分层讲解成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/professional-courses/explanations")
  public ResponseEntity<?> op035(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 专业课真题分层讲解。
    return api.execute("op035", paths, body, request);
  }

  /**
   * 专业课考点预测；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/professional-courses/predictions}；操作标识：{@code op036}。</p>
   * <p>契约说明：fromYear &lt;= toYear &lt; targetYear；结果 kind=prediction，须标明非官方预测。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 PredictionInput。</p>
   * <p>响应约定：202 专业课考点预测成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/professional-courses/predictions")
  public ResponseEntity<?> op036(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 专业课考点预测。
    return api.execute("op036", paths, body, request);
  }
}
