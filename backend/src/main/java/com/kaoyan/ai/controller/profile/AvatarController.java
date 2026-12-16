/**
 * 文件说明：虚拟导学助手与互动的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 */
package com.kaoyan.ai.controller.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 虚拟导学助手与互动的 HTTP 接口入口，将请求参数交给 ApiExecutor，按 OpenAPI 操作组织业务调用及统一响应。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/avatar/assets}；{@code GET /api/v1/avatar/preferences}；{@code PUT /api/v1/avatar/preferences}；{@code POST /api/v1/avatar/interactions}；{@code POST /api/v1/avatar/checkins}；{@code GET /api/v1/avatar/supervision}；{@code GET /api/v1/avatar/reminders}；{@code PUT /api/v1/avatar/reminders}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}。</p>
 */
@RestController
public class AvatarController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;

  /**
   * 创建AvatarController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public AvatarController(ApiExecutor api, FileService files, EventService events) { // 初始化AvatarController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
  }

  /**
   * 获取数字人形象与动作素材；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/avatar/assets}；操作标识：{@code op011}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：query shapeId（可选）：公开资源 UUID；禁止数字 ID。</p>
   * <p>响应约定：200 获取数字人形象与动作素材成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/avatar/assets")
  public ResponseEntity<?> op011(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取数字人形象与动作素材。
    return api.execute("op011", paths, body, request);
  }

  /**
   * 获取数字人偏好；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/avatar/preferences}；操作标识：{@code op012}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>响应约定：200 获取数字人偏好成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/avatar/preferences")
  public ResponseEntity<?> op012(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取数字人偏好。
    return api.execute("op012", paths, body, request);
  }

  /**
   * 更新形象模式声音与提醒时间；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code PUT /api/v1/avatar/preferences}；操作标识：{@code op013}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 AvatarPreferences。</p>
   * <p>响应约定：200 更新形象模式声音与提醒时间成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PutMapping("/api/v1/avatar/preferences")
  public ResponseEntity<?> op013(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 更新形象模式声音与提醒时间。
    return api.execute("op013", paths, body, request);
  }

  /**
   * 文字或语音互动；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/avatar/interactions}；操作标识：{@code op014}。</p>
   * <p>契约说明：contextId 为客户端生成并在当前登录会话复用的 UUID；返回任务 kind=avatarInteraction。语音授权由浏览器用户操作触发；语音失败允许文字降级。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 AvatarInteractionInput。</p>
   * <p>响应约定：202 文字或语音互动成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/avatar/interactions")
  public ResponseEntity<?> op014(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 文字或语音互动。
    return api.execute("op014", paths, body, request);
  }

  /**
   * 每日打卡；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/avatar/checkins}；操作标识：{@code op015}。</p>
   * <p>契约说明：localDate 必须等于 Asia/Shanghai 当日；用户+日期唯一，不同幂等键也返回已有打卡，不累加次数。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。；header Idempotency-Key（必填）：同用户同操作同键，24 小时内同体重放返回原始响应；不同体 409。。</p>
   * <p>请求正文：application/json，模型 CheckinInput。</p>
   * <p>响应约定：201 每日打卡成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/avatar/checkins")
  public ResponseEntity<?> op015(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 每日打卡。
    return api.execute("op015", paths, body, request);
  }

  /**
   * 获取督学状态与鼓励；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/avatar/supervision}；操作标识：{@code op016}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：query date（必填）：YYYY-MM-DD，用户本地日期。</p>
   * <p>响应约定：200 获取督学状态与鼓励成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/avatar/supervision")
  public ResponseEntity<?> op016(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取督学状态与鼓励。
    return api.execute("op016", paths, body, request);
  }

  /**
   * 获取督学提醒设置；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/avatar/reminders}；操作标识：{@code op017}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>响应约定：200 获取督学提醒设置成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/avatar/reminders")
  public ResponseEntity<?> op017(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取督学提醒设置。
    return api.execute("op017", paths, body, request);
  }

  /**
   * 更新督学提醒设置；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code PUT /api/v1/avatar/reminders}；操作标识：{@code op018}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 ReminderPreferences。</p>
   * <p>响应约定：200 更新督学提醒设置成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PutMapping("/api/v1/avatar/reminders")
  public ResponseEntity<?> op018(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 更新督学提醒设置。
    return api.execute("op018", paths, body, request);
  }
}
