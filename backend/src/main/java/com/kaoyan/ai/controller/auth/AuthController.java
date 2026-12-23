/**
 * 文件说明：账号认证 HTTP 接口入口，处理邮箱注册登录、角色切换、令牌刷新、密码重置及邀请激活。
 */
package com.kaoyan.ai.controller.auth;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.service.auth.*;
import com.kaoyan.ai.web.crypto.DecryptBody;
import jakarta.servlet.http.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 账号认证 HTTP 接口入口，处理邮箱注册登录、角色切换、令牌刷新、密码重置及邀请激活。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code POST /api/v1/auth/register}；{@code POST /api/v1/auth/login}；{@code POST /api/v1/auth/workspace}；{@code POST /api/v1/auth/refresh}；{@code POST /api/v1/auth/email/code}；{@code POST /api/v1/auth/password/reset}；{@code POST /api/v1/auth/password/change}；{@code POST /api/v1/auth/invitation/check}；{@code POST /api/v1/auth/invitation/activate}；{@code POST /api/v1/auth/email/change-code}；{@code POST /api/v1/auth/email/change}；{@code GET /api/v1/auth/me}；{@code POST /api/v1/auth/logout}。</p>
 * <p>主要协作依赖：{@code EmailAuthService auth}；{@code AccountLifecycle lifecycle}；{@code JwtService jwt}；{@code SessionService sessions}。</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final EmailAuthService auth;
  private final AccountLifecycle lifecycle;
  private final JwtService jwt;
  private final SessionService sessions;
  /**
   * 创建AuthController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param auth 邮箱注册登录业务服务
   * @param lifecycle 账号生命周期服务
   * @param jwt JWT 与刷新会话管理服务
   * @param sessions 请求身份和会话辅助服务
   */
  public AuthController(EmailAuthService auth, AccountLifecycle lifecycle, JwtService jwt, SessionService sessions) { // 初始化AuthController，保存依赖或初始数据。
    this.auth = auth; this.lifecycle = lifecycle; this.jwt = jwt; this.sessions = sessions;
  }
  /**
   * 注册并登录（JWT）；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/register}；操作标识：{@code op082}。</p>
   * <p>契约说明：验证邮箱并注册学生账号。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 AuthRegisterInput。</p>
   * <p>响应约定：201 注册并登录（JWT）成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；409 VERSION_CONFLICT,INVALID_STATE,IDEMPOTENCY_MISMATCH,PLAN_NOT_DRAFT,EXAM_CLOSED,ACCOUNT_EXISTS；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/register")
  public ResponseEntity<?> register(@DecryptBody JsonNode body, HttpServletRequest request, HttpServletResponse response) { // 注册并登录（JWT）。
    return result(201, auth.register(body, request, response), request);
  }
  /**
   * 登录（JWT）；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/login}；操作标识：{@code op083}。</p>
   * <p>契约说明：按邮箱和密码验证并签发 JWT。角色和权限来自数据库。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 AuthLoginInput。</p>
   * <p>响应约定：200 登录（JWT）成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/login")
  public ResponseEntity<?> login(@DecryptBody JsonNode body, HttpServletRequest request, HttpServletResponse response) { // 登录（JWT）。
    return result(200, auth.login(body, request, response, false), request);
  }
  /**
   * 切换已获授工作空间；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/workspace}；操作标识：{@code op114}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request114。</p>
   * <p>响应约定：200 切换已获授工作空间；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/workspace")
  public ResponseEntity<?> workspace(@DecryptBody JsonNode body, HttpServletRequest request, HttpServletResponse response) { // 切换已获授工作空间。
    return result(200, auth.switchRole(body, request, response), request);
  }
  /**
   * 轮换刷新令牌并续期访问令牌；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/refresh}；操作标识：{@code authRefresh}。</p>
   * <p>契约说明：通过 HttpOnly REFRESH_TOKEN Cookie 续期，必须携带 X-CSRF-Token。刷新凭证轮换且不延长绝对有效期；空闲超时、过期、账号变更或旧凭证重用均拒绝，重用会撤销该会话。访问 JWT 过期不阻止此接口。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>响应约定：204 退出登录并撤销 JWT成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/refresh")
  public ResponseEntity<?> refresh(HttpServletRequest request, HttpServletResponse response) { // 轮换刷新令牌并续期访问令牌。
    jwt.refresh(request, response);
    return ResponseEntity.noContent().build();
  }
  /**
   * 请求邮箱验证码；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/email/code}；操作标识：{@code op115}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request115。</p>
   * <p>响应约定：202 请求邮箱验证码；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/email/code")
  public ResponseEntity<?> code(@DecryptBody JsonNode body, HttpServletRequest request) { // 请求邮箱验证码。
    String message = lifecycle.requestCode(body, request.getRemoteAddr());
    return result(202, obj("accepted", true, "message", message), request);
  }
  /**
   * 重置密码；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/password/reset}；操作标识：{@code op116}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request116。</p>
   * <p>响应约定：204 重置密码；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/password/reset")
  public ResponseEntity<?> reset(@DecryptBody JsonNode body) { // 重置密码。
    lifecycle.reset(body);
    return ResponseEntity.noContent().build();
  }
  /**
   * 已登录用户修改密码；校验当前密码后更新密码并撤销全部旧凭证。
   * <p>HTTP 接口：{@code POST /api/v1/auth/password/change}；操作标识：{@code op914}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 AuthPasswordChangeInput。</p>
   * <p>响应约定：204 修改密码成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/password/change")
  public ResponseEntity<?> changePassword(@DecryptBody JsonNode body, HttpServletRequest request) { // 已登录用户修改密码。
    lifecycle.changePassword(sessions.user(request), body, String.valueOf(request.getAttribute("traceId")));
    return ResponseEntity.noContent().build();
  }
  /**
   * 验证邀请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/invitation/check}；操作标识：{@code op117}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request117。</p>
   * <p>响应约定：200 验证邀请；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/invitation/check")
  public ResponseEntity<?> invitation(@DecryptBody JsonNode body, HttpServletRequest request) { // 验证邀请。
    AccountInputs.fields(body, "token");
    return result(200, lifecycle.invitation(AccountInputs.string(body,"token")), request);
  }
  /**
   * 激活或认领账号；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/invitation/activate}；操作标识：{@code op118}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request118。</p>
   * <p>响应约定：204 激活或认领账号；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/invitation/activate")
  public ResponseEntity<?> activate(@DecryptBody JsonNode body) { // 激活或认领账号。
    lifecycle.activate(body);
    return ResponseEntity.noContent().build();
  }
  /**
   * 向新邮箱发送验证码；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/email/change-code}；操作标识：{@code op119}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request119。</p>
   * <p>响应约定：202 向新邮箱发送验证码；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/email/change-code")
  public ResponseEntity<?> changeCode(@DecryptBody JsonNode body, HttpServletRequest request) { // 向新邮箱发送验证码。
    lifecycle.sendChange(sessions.user(request), body, request.getRemoteAddr());
    return result(202, obj("accepted", true), request);
  }
  /**
   * 确认更换邮箱；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/email/change}；操作标识：{@code op120}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request120。</p>
   * <p>响应约定：204 确认更换邮箱；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/email/change")
  public ResponseEntity<?> change(@DecryptBody JsonNode body, HttpServletRequest request) { // 确认更换邮箱。
    lifecycle.changeEmail(sessions.user(request), body, String.valueOf(request.getAttribute("traceId")));
    return ResponseEntity.noContent().build();
  }
  /**
   * 获取当前登录用户；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/auth/me}；操作标识：{@code op084}。</p>
   * <p>契约说明：恢复当前登录身份；支持 AUTH_TOKEN Cookie、Bearer JWT 或旧 Session。无有效身份返回401。 登录返回当前激活角色、已分配角色及权限列表；所选角色必须已由服务器授予。</p>
   * <p>响应约定：200 获取当前登录用户成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/me")
  public ResponseEntity<?> me(HttpServletRequest request) { // 获取当前登录用户。
     return result(200, auth.current(request), request); }
  /**
   * 退出登录并撤销 JWT；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/auth/logout}；操作标识：{@code op085}。</p>
   * <p>契约说明：撤销当前 JWT、清除 AUTH_TOKEN Cookie 并销毁 SESSION/CSRF；204 无响应体。 访问令牌过期后仍可用刷新Cookie退出，撤销两类凭证；无凭证时幂等返回204，仍须CSRF。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>响应约定：204 退出登录并撤销 JWT成功；400 INVALID_REQUEST；401 UNAUTHENTICATED,INVALID_CREDENTIALS；403 FORBIDDEN,CSRF_REJECTED；422 VALIDATION_FAILED,INSUFFICIENT_INPUT；429 RATE_LIMITED；500 INTERNAL_ERROR。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/logout")
  public ResponseEntity<?> logout(HttpServletRequest request, HttpServletResponse response) { // 退出登录并撤销 JWT。
    jwt.revoke(request, response);
    sessions.logout(request);
    return ResponseEntity.noContent().build();
  }
  /**
   * 按指定 HTTP 状态封装认证业务结果，补充统一响应字段和请求追踪标识。
   *
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param data 当前流程的业务数据
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  private ResponseEntity<?> result(int status, JsonNode data, HttpServletRequest request) { // 按指定 HTTP 状态封装认证业务结果，补充统一响应字段和请求追踪标识。
    return ResponseEntity.status(status).body(obj("code", "OK", "message", "操作成功", "data", data, "traceId", request.getAttribute("traceId")));
  }
}
