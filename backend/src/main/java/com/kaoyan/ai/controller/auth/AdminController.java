/**
 * 文件说明：管理员 HTTP 接口入口，接收用户管理、角色分配、角色权限、平台配置和审计查询请求。
 */
package com.kaoyan.ai.controller.auth;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.service.auth.AdminAccounts;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.auth.SystemLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 管理员 HTTP 接口入口，接收用户管理、角色分配、角色权限、平台配置和审计查询请求。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/admin/users}；{@code GET /api/v1/admin/users/legacy}；{@code GET /api/v1/admin/users/{id}}；{@code PATCH /api/v1/admin/users/{id}}；{@code PUT /api/v1/admin/users/{id}/roles}；{@code POST /api/v1/admin/users/{id}/disable}；{@code POST /api/v1/admin/users/{id}/enable}；{@code POST /api/v1/admin/teachers}；{@code POST /api/v1/admin/users/{id}/legacy-binding}；{@code POST /api/v1/admin/users/{id}/invitation/resend}；{@code POST /api/v1/admin/users/{id}/invitation/cancel}；{@code GET /api/v1/admin/roles}；{@code GET /api/v1/admin/permissions}；{@code PATCH /api/v1/admin/roles/{role}}；{@code PUT /api/v1/admin/roles/{role}/permissions}；{@code GET /api/v1/admin/audit}；{@code GET /api/v1/admin/settings}；{@code PUT /api/v1/admin/settings}。</p>
 * <p>主要协作依赖：{@code AdminAccounts admin}；{@code SessionService sessions}。</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
  private final AdminAccounts admin;
  private final SessionService sessions;
  private final SystemLogService systemLogs;

  /**
   * 创建AdminController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param admin 管理员账号业务服务
   * @param sessions 请求身份和会话辅助服务
   * @param systemLogs 系统运行日志查询服务
   */
  AdminController(AdminAccounts admin, SessionService sessions, SystemLogService systemLogs) { // 初始化AdminController，保存依赖或初始数据。
    this.admin = admin;
    this.sessions = sessions;
    this.systemLogs = systemLogs;
  }

  /**
   * 查看账号列表；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/users}；操作标识：{@code op121}。</p>
   * <p>请求参数：query page（可选）；query email（可选）；query role（可选）。</p>
   * <p>响应约定：200 查看账号列表；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param page 从接口读取的页码
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/users")
  public Object users(@RequestParam(defaultValue="") String email, @RequestParam(defaultValue="") String role,
      @RequestParam(defaultValue="0") int page, HttpServletRequest request) { // 查看账号列表。
    return wrap(admin.users(email,role,page),request);
  }
  /**
   * 查看待认领历史账号；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/users/legacy}；操作标识：{@code op122}。</p>
   * <p>响应约定：200 查看待认领历史账号；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/users/legacy")
  public Object legacy(HttpServletRequest request) { // 查看待认领历史账号。
     return wrap(admin.legacy(),request); }
  /**
   * 查看用户详情；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/users/{id}}；操作标识：{@code op123}。</p>
   * <p>请求参数：path id（必填）。</p>
   * <p>响应约定：200 查看用户详情；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/users/{id}")
  public Object user(@PathVariable String id,HttpServletRequest request) { // 查看用户详情。
     return wrap(admin.user(id),request); }
  /**
   * 编辑用户姓名；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PATCH /api/v1/admin/users/{id}}；操作标识：{@code op124}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request124。</p>
   * <p>响应约定：200 编辑用户姓名；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PatchMapping("/users/{id}")
  public Object rename(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 编辑用户姓名。
    admin.renameUser(id,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 变更用户角色；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PUT /api/v1/admin/users/{id}/roles}；操作标识：{@code op125}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request125。</p>
   * <p>响应约定：200 变更用户角色；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PutMapping("/users/{id}/roles")
  public Object assign(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 变更用户角色。
    admin.assign(id,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 停用账号；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/users/{id}/disable}；操作标识：{@code op126}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request126。</p>
   * <p>响应约定：200 停用账号；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PostMapping("/users/{id}/disable")
  public Object disable(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 停用账号。
    admin.disable(id,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 启用账号；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/users/{id}/enable}；操作标识：{@code op127}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request127。</p>
   * <p>响应约定：200 启用账号；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PostMapping("/users/{id}/enable")
  public Object enable(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 启用账号。
    admin.enable(id,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 发放老师账号；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/teachers}；操作标识：{@code op130}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request130。</p>
   * <p>响应约定：201 发放老师账号；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/teachers")
  public ResponseEntity<?> create(@RequestBody JsonNode body,HttpServletRequest request) { // 发放老师账号。
    return delivery(admin.createTeacher(body,action(request)),request,201);
  }
  /**
   * 发起历史账号邮箱认领；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/users/{id}/legacy-binding}；操作标识：{@code op131}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request131。</p>
   * <p>响应约定：202 发起历史账号邮箱认领；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/users/{id}/legacy-binding")
  public ResponseEntity<?> bind(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 发起历史账号邮箱认领。
    return delivery(admin.bindLegacy(id,body,action(request)),request,202);
  }
  /**
   * 重发邀请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/users/{id}/invitation/resend}；操作标识：{@code op128}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request128。</p>
   * <p>响应约定：202 重发邀请；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/users/{id}/invitation/resend")
  public ResponseEntity<?> resend(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 重发邀请。
    return delivery(admin.resend(id,body,action(request)),request,202);
  }
  /**
   * 取消邀请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/admin/users/{id}/invitation/cancel}；操作标识：{@code op129}。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request129。</p>
   * <p>响应约定：200 取消邀请；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PostMapping("/users/{id}/invitation/cancel")
  public Object cancel(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request) { // 取消邀请。
    admin.cancel(id,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 查看角色和权限；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/roles}；操作标识：{@code op132}。</p>
   * <p>响应约定：200 查看角色和权限；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/roles")
  public Object roles(HttpServletRequest request) { // 查看角色和权限。
     return wrap(admin.roles(),request); }
  /**
   * 查看权限目录；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/permissions}；操作标识：{@code op133}。</p>
   * <p>响应约定：200 查看权限目录；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/permissions")
  public Object permissions(HttpServletRequest request) { // 查看权限目录。
     return wrap(admin.permissions(),request); }
  /**
   * 编辑角色名称；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PATCH /api/v1/admin/roles/{role}}；操作标识：{@code op134}。</p>
   * <p>请求参数：path role（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request134。</p>
   * <p>响应约定：200 编辑角色名称；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PatchMapping("/roles/{role}")
  public Object renameRole(@PathVariable String role,@RequestBody JsonNode body,HttpServletRequest request) { // 编辑角色名称。
    admin.renameRole(role,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 更新角色权限；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PUT /api/v1/admin/roles/{role}/permissions}；操作标识：{@code op135}。</p>
   * <p>请求参数：path role（必填）；header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request135。</p>
   * <p>响应约定：200 更新角色权限；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PutMapping("/roles/{role}/permissions")
  public Object assignPermissions(@PathVariable String role,@RequestBody JsonNode body,HttpServletRequest request) { // 更新角色权限。
    admin.assignPermissions(role,body,action(request)); return wrap(obj("updated",true),request);
  }
  /**
   * 查看管理审计记录；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/audit}；操作标识：{@code op136}。</p>
   * <p>请求参数：query page（可选）。</p>
   * <p>响应约定：200 查看管理审计记录；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param page 从接口读取的页码
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/audit")
  public Object logs(@RequestParam(defaultValue="0") int page,HttpServletRequest request) { // 查看管理审计记录。
     return wrap(admin.logs(page),request); }
  /**
   * 查看系统运行日志尾部，支持按来源、级别和关键字筛选。
   * <p>HTTP 接口：{@code GET /api/v1/admin/system-logs}。</p>
   * <p>请求参数：query source（可选，all 或 error）；query level（可选）；query keyword（可选）；query limit（可选）。</p>
   * <p>响应约定：200 成功返回日志条目；401 未登录；403 缺少系统日志读取权限。</p>
   *
   * @param source 日志来源：all 为全量运行日志，error 为仅错误日志
   * @param level 日志级别：ALL、ERROR、WARN、INFO、DEBUG、TRACE
   * @param keyword 关键字，匹配正文、traceId、线程或类名
   * @param limit 返回条数上限，最大 200
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含日志条目和日志文件信息的业务数据
   */
  @GetMapping("/system-logs")
  public Object systemLogs(@RequestParam(defaultValue="all") String source,
      @RequestParam(defaultValue="ALL") String level, @RequestParam(defaultValue="") String keyword,
      @RequestParam(defaultValue="100") int limit, HttpServletRequest request) { // 查看系统运行日志。
    return wrap(systemLogs.view(source, level, keyword, limit), request);
  }
  /**
   * AdminController 提供 GET /api/v1/admin/system-logs 接口，调用 SystemLogService.java
   * 查看平台配置；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/admin/settings}；操作标识：{@code op137}。</p>
   * <p>响应约定：200 查看平台配置；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/settings")
  public Object settings(HttpServletRequest request) { // 查看平台配置。
     return wrap(admin.settings(),request); }
  /**
   * 更新平台配置；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PUT /api/v1/admin/settings}；操作标识：{@code op138}。</p>
   * <p>请求参数：header X-CSRF-Token（必填）：从 GET /session/csrf 获取；登录也须携带。。</p>
   * <p>请求正文：application/json，模型 Request138。</p>
   * <p>响应约定：200 更新平台配置；400 请求失败；401 请求失败；403 请求失败；404 请求失败；409 请求失败；422 请求失败；429 请求失败；500 请求失败；503 请求失败。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PutMapping("/settings")
  public Object updateSettings(@RequestBody JsonNode body,HttpServletRequest request) { // 更新平台配置。
    admin.settings(body,action(request)); return wrap(obj("updated",true),request);
  }

  /**
   * 将业务结果封装为统一成功响应，补充业务状态、提示和请求追踪标识。
   *
   * @param data 当前流程的业务数据
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private Object wrap(Object data,HttpServletRequest request) { // 将业务结果封装为统一成功响应，补充业务状态、提示和请求追踪标识。
    return obj("code","OK","message","操作成功","data",data,"traceId",request.getAttribute("traceId"));
  }

  /**
   * 根据邀请投递结果选择成功或邮件暂不可用状态，并保留可供重发的业务信息。
   *
   * @param result 当前步骤返回的业务或模型结果
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param successStatus 成功投递或创建时采用的 HTTP 状态码
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  private ResponseEntity<?> delivery(Object result,HttpServletRequest request,int successStatus) { // 根据邀请投递结果选择成功或邮件暂不可用状态，并保留可供重发的业务信息。
    if (result instanceof JsonNode node && "FAILED".equals(node.path("deliveryStatus").asText()))
      return ResponseEntity.status(503).body(obj("code","MAIL_UNAVAILABLE","message","邀请未发送，可在用户列表重新发送",
          "data",result,"traceId",request.getAttribute("traceId")));
    return ResponseEntity.status(successStatus).body(wrap(result,request));
  }

  /**
   * 从当前认证会话和请求提取操作者、追踪标识及来源，生成管理审计上下文。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 处理得到的 {@code AdminAccounts.Action} 对象，供调用链后续步骤使用
   */
  private AdminAccounts.Action action(HttpServletRequest request) { // 从当前认证会话和请求提取操作者、追踪标识及来源，生成管理审计上下文。
    return new AdminAccounts.Action(sessions.user(request),String.valueOf(request.getAttribute("traceId")),request.getRemoteAddr());
  }
}
