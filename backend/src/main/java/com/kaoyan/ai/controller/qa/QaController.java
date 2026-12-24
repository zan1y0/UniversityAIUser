/**
 * 文件说明：智能答疑会话的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 */
package com.kaoyan.ai.controller.qa;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 智能答疑会话的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code POST /api/v1/qa/conversations}；{@code POST /api/v1/qa/image-recognitions}；{@code POST /api/v1/qa/conversations/{id}/messages}；{@code GET /api/v1/qa/conversations/{id}/messages}；{@code GET /api/v1/qa/messages/{id}}；{@code POST /api/v1/qa/messages/{id}/cancel}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}。</p>
 */
// 【答辩】AI 答疑接口入口：op037 建会话、op038 图片识别、op039 发消息、op040 查历史，op041/op042 为后端补充接口。
@RestController
public class QaController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;

  /**
   * 创建QaController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public QaController(ApiExecutor api, FileService files, EventService events) { // 初始化QaController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
  }

  /**
   * 创建多轮答疑会话；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/qa/conversations}；操作标识：{@code op037}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 ConversationInput。</p>
   * <p>响应约定：201 创建多轮答疑会话成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/qa/conversations")
  public ResponseEntity<?> op037(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 创建多轮答疑会话。
    return api.execute("op037", paths, body, request);
  }

  /**
   * 识别题目图片；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/qa/image-recognitions}；操作标识：{@code op038}。</p>
   * <p>契约说明：只允许当前用户 qaImage 附件；结果 kind=recognition，必须人工确认题干后发送。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 RecognitionInput。</p>
   * <p>响应约定：202 识别题目图片成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/qa/image-recognitions")
  public ResponseEntity<?> op038(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 识别题目图片。
    return api.execute("op038", paths, body, request);
  }

  /**
   * 发送文字题或已确认图片题；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/qa/conversations/{id}/messages}；操作标识：{@code op039}。</p>
   * <p>契约说明：requestId 必须与 Idempotency-Key 相同；先保存输入再生成，contextVersion 并发校验。resultUrl=/api/v1/qa/messages/{messageId}，任务 kind=qa；图片仅返回启发式思路。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 QaMessageInput。</p>
   * <p>响应约定：202 发送文字题或已确认图片题成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/qa/conversations/{id}/messages")
  public ResponseEntity<?> op039(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 发送文字题或已确认图片题。
    return api.execute("op039", paths, body, request);
  }

  /**
   * 分页获取会话消息；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/qa/conversations/{id}/messages}；操作标识：{@code op040}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；query page（可选）：page；query pageSize（可选）：pageSize。</p>
   * <p>响应约定：200 分页获取会话消息成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/qa/conversations/{id}/messages")
  public ResponseEntity<?> op040(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 分页获取会话消息。
    return api.execute("op040", paths, body, request);
  }

  /**
   * 获取最终答疑消息；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/qa/messages/{id}}；操作标识：{@code op041}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料。</p>
   * <p>响应约定：200 获取最终答疑消息成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/qa/messages/{id}")
  public ResponseEntity<?> op041(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取最终答疑消息。
    return api.execute("op041", paths, body, request);
  }

  /**
   * 取消生成；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/qa/messages/{id}/cancel}；操作标识：{@code op042}。</p>
   * <p>契约说明：已取消时返回现有消息；完成后不可取消，409 INVALID_STATE。取消后的晚到结果不得复活。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 CancelMessageInput。</p>
   * <p>响应约定：200 取消生成成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/qa/messages/{id}/cancel")
  public ResponseEntity<?> op042(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 取消生成。
    return api.execute("op042", paths, body, request);
  }
}
