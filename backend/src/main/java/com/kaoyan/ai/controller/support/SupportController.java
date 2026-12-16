/**
 * 文件说明：公共支撑接口入口，提供 CSRF、兼容登录会话、文件上传下载及后台任务和事件访问。
 */
package com.kaoyan.ai.controller.support;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ApiExecutor;
import com.kaoyan.ai.infrastructure.storage.FileService;
import com.kaoyan.ai.service.auth.EmailAuthService;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.event.EventService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 公共支撑接口入口，提供 CSRF、兼容登录会话、文件上传下载及后台任务和事件访问。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/session/csrf}；{@code POST /api/v1/session/login}；{@code POST /api/v1/session/logout}；{@code GET /api/v1/profile}；{@code PUT /api/v1/profile}；{@code POST /api/v1/files}；{@code POST /api/v1/avatar/attachments}；{@code GET /api/v1/files/{id}}；{@code DELETE /api/v1/files/{id}}；{@code GET /api/v1/jobs/{id}}；{@code GET /api/v1/events}。</p>
 * <p>主要协作依赖：{@code ApiExecutor api}；{@code FileService files}；{@code EventService events}；{@code EmailAuthService auth}；{@code JwtService jwt}。</p>
 */
@RestController
public class SupportController {
  private final ApiExecutor api;
  private final FileService files;
  private final EventService events;
  private final EmailAuthService auth;
  private final JwtService jwt;

  /**
   * 创建SupportController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param api 统一契约接口执行器
   * @param files 文件存储与内容校验服务
   * @param events 持久化事件发布和 SSE 推送服务
   * @param auth 邮箱注册登录业务服务
   * @param jwt JWT 与刷新会话管理服务
   */
  public SupportController(ApiExecutor api, FileService files, EventService events, EmailAuthService auth, JwtService jwt) { // 初始化SupportController，保存依赖或初始数据。
    this.api = api;
    this.files = files;
    this.events = events;
    this.auth = auth;
    this.jwt = jwt;
  }

  /**
   * 获取 CSRF 令牌；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/session/csrf}；操作标识：{@code op001}。</p>
   * <p>契约说明：建立或复用 SESSION Cookie 并返回与其绑定的 CSRF 令牌。注册或登录成功后令牌轮换，须重新获取。JWT/Bearer 写请求仍需同一 SESSION Cookie 和 X-CSRF-Token。此接口不代表已登录。</p>
   * <p>响应约定：200 获取 CSRF 令牌成功；400 INVALID_REQUEST；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/session/csrf")
  public ResponseEntity<?> op001(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取 CSRF 令牌。
    return api.execute("op001", paths, body, request);
  }

  /**
   * 旧版 Session 登录（兼容）；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/session/login}；操作标识：{@code op002}。</p>
   * <p>契约说明：按邮箱和密码验证并建立 Session。角色和权限来自数据库。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 LoginInput。</p>
   * <p>响应约定：200 登录成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/session/login")
  public ResponseEntity<?> op002(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request, HttpServletResponse response) { // 旧版 Session 登录（兼容）。
    return ResponseEntity.ok(obj("code", "OK", "message", "操作成功",
        "data", auth.login(body, request, response, true), "traceId", request.getAttribute("traceId")));
  }

  /**
   * 旧版 Session 退出（兼容）；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code POST /api/v1/session/logout}；操作标识：{@code op003}。</p>
   * <p>契约说明：只销毁 Session，不撤销 AUTH_TOKEN JWT。JWT 登录必须调用 POST /api/v1/auth/logout 退出。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>响应约定：204 成功，无响应体；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/session/logout")
  public ResponseEntity<?> op003(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request, HttpServletResponse response) { // 旧版 Session 退出（兼容）。
    jwt.revoke(request, response);
    return api.execute("op003", paths, body, request);
  }

  /**
   * 获取本人备考档案；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/profile}；操作标识：{@code op004}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>响应约定：200 获取本人备考档案成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/profile")
  public ResponseEntity<?> op004(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 获取本人备考档案。
    return api.execute("op004", paths, body, request);
  }

  /**
   * 替换本人备考档案；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code PUT /api/v1/profile}；操作标识：{@code op005}。</p>
   * <p>契约说明：完整替换可编辑档案；version 与数据库当前版本一致后递增。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 ProfileInput。</p>
   * <p>响应约定：200 替换本人备考档案成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PutMapping("/api/v1/profile")
  public ResponseEntity<?> op005(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 替换本人备考档案。
    return api.execute("op005", paths, body, request);
  }

  /**
   * 上传私有图片或音频；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/files}；操作标识：{@code op006}。</p>
   * <p>契约说明：总文件大小 &lt;=10MiB；qaImage 仅 JPEG/PNG/WebP；音频仅 WAV/MP3/WebM/Ogg，最长 600秒；服务端校验魔数、用途与归属。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：multipart/form-data，模型 FileInput。</p>
   * <p>响应约定：201 上传私有图片或音频成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param file 上传的文件对象
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/files")
  public ResponseEntity<?> op006(
      @RequestParam MultipartFile file, @RequestParam String purpose, HttpServletRequest request) { // 上传私有图片或音频。
    return files.upload(file, purpose, request);
  }

  /**
   * 接收聊天附件文件并交给文件服务校验类型、大小和用户归属，返回上传结果。
   * <p>HTTP 接口：{@code POST /api/v1/avatar/attachments}；操作标识：{@code op086}。</p>
   * <p>契约说明：仅上传并返回私有附件 id，可经 GET /api/v1/files/{id} 下载、DELETE 删除；文件非空且最多10MiB。当前 /avatar/interactions 尚不支持 chatAttachment id；本接口不会解析附件或将其交给模型。语音互动请使用 /files 的 avatarAudio 用途。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：multipart/form-data，模型 ChatAttachmentInput。</p>
   * <p>响应约定：201 上传数字人聊天附件成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param file 上传的文件对象
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   * @throws java.io.IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @PostMapping("/api/v1/avatar/attachments")
  public ResponseEntity<?> uploadChatAttachment(@RequestParam MultipartFile file, HttpServletRequest request)
      throws java.io.IOException { // 接收聊天附件文件并交给文件服务校验类型、大小和用户归属，返回上传结果。
    return files.uploadChatAttachment(file, request);
  }

  /**
   * 下载本人私有附件；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/files/{id}}；操作标识：{@code op007}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料。</p>
   * <p>响应约定：200 原始文件流；非 JSON 包装；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/files/{id}")
  public ResponseEntity<?> op007(@PathVariable String id, HttpServletRequest request) { // 下载本人私有附件。
    return files.download(id, request);
  }

  /**
   * 删除本人附件；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code DELETE /api/v1/files/{id}}；操作标识：{@code op008}。</p>
   * <p>契约说明：首先撤销访问，再异步物理清除；正在引用的附件返回 409 INVALID_STATE。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>响应约定：204 成功，无响应体；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @DeleteMapping("/api/v1/files/{id}")
  public ResponseEntity<?> op008(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 删除本人附件。
    return api.execute("op008", paths, body, request);
  }

  /**
   * 查询本人异步任务及类型化结果；由统一执行器完成契约校验、业务调用及响应封装。
   * <p>HTTP 接口：{@code GET /api/v1/jobs/{id}}；操作标识：{@code op009}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：path id（必填）：资源 UUID；必须属于当前会话用户或公开资料。</p>
   * <p>响应约定：200 查询本人异步任务及类型化结果成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/jobs/{id}")
  public ResponseEntity<?> op009(
      @PathVariable Map<String, String> paths,
      @RequestBody(required = false) JsonNode body,
      HttpServletRequest request) { // 查询本人异步任务及类型化结果。
    return api.execute("op009", paths, body, request);
  }

  /**
   * 订阅本人 SSE 事件；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/events}；操作标识：{@code op010}。</p>
   * <p>契约说明：正式契约 v1.1.0；数据来源与授权由服务端验证。</p>
   * <p>请求参数：header Last-Event-ID（可选）：重连游标；仅回放持久化完成事件与通知；增量事件不持久回放。。</p>
   * <p>响应约定：200 UTF-8 SSE，15秒注释心跳；id=eventId，event=type，data 按 EventPayload 验证。完成后拉取最终资源；游标过期发 policy 等已有事件不可伪造，客户端重新查询通知/资源。；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；404 RESOURCE_NOT_FOUND；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR；503 DEPENDENCY_UNAVAILABLE；504 PROVIDER_TIMEOUT。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 已登记的 SSE 长连接，后续由事件服务持续推送或结束
   */
  @GetMapping("/api/v1/events")
  public org.springframework.web.servlet.mvc.method.annotation.SseEmitter op010(
      HttpServletRequest request) { // 订阅本人 SSE 事件。
    return events.subscribe(request);
  }
}
