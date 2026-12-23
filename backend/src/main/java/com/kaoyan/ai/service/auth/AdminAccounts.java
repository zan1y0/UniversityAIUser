/**
 * 文件说明：管理员业务服务，使用方法权限控制用户管理、角色分配和角色权限维护，防止越权并记录审计。
 */
package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.service.auth.AccountInputs.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管理员业务服务，使用方法权限控制用户管理、角色分配和角色权限维护，防止越权并记录审计。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code IdentityMapper accounts}；{@code RbacMapper roles}；{@code AccountLifecycle lifecycle}。</p>
 */
@Service
public class AdminAccounts {
  /**
   * 管理操作审计上下文，保存操作者、追踪标识和请求来源。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param actor 执行管理动作的用户 ID
   * @param trace 请求追踪标识，供日志和审计关联
   * @param source 请求来源、数据来源或推理来源标识
   */
  public record Action(String actor, String trace, String source) {}
  private static final Set<String> ROLES = Set.of("STUDENT", "TEACHER", "ADMIN");
  private static final String SETTING = "platform.announcement";
  private final IdentityMapper accounts;
  private final RbacMapper roles;
  private final AccountLifecycle lifecycle;

  /**
   * 创建AdminAccounts实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param accounts 账号查询或持久化依赖
   * @param roles 用户角色持久化或角色集合
   * @param lifecycle 账号生命周期服务
   */
  AdminAccounts(IdentityMapper accounts, RbacMapper roles, AccountLifecycle lifecycle) { // 初始化AdminAccounts，保存依赖或初始数据。
    this.accounts = accounts;
    this.roles = roles;
    this.lifecycle = lifecycle;
  }

  /**
   * 将管理员首次引导请求交给账号生命周期服务，复用邀请、验证和审计流程。
   *
   * @param rawEmail 尚未规范化的邮箱输入
   * @param rawPassword 尚未校验或哈希的口令输入
   * @param displayName 对外展示名称
   */
  public void bootstrap(String rawEmail, String rawPassword, String displayName) { // 将管理员首次引导请求交给账号生命周期服务，复用邀请、验证和审计流程。
    lifecycle.bootstrap(rawEmail, rawPassword, displayName);
  }

  /**
   * 校验邮箱与角色筛选条件，分页读取用户并补充各用户的角色列表。
   * <p>权限前置条件：{@code hasAuthority('user:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param page 从接口读取的页码
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('user:list')")
  public Object users(String email, String role, int page) { // 校验邮箱与角色筛选条件，分页读取用户并补充各用户的角色列表。
    String query = email.strip().toLowerCase(java.util.Locale.ROOT);
    require(query.length() <= 254 && (role.isEmpty() || ROLES.contains(role)), "筛选条件无效");
    List<Map<String,Object>> list = accounts.users(query, role, offset(page));
    return obj("items", list.stream().map(this::withRoles).toList(), "page", page);
  }

  /**
   * 读取指定账号、角色与邀请投递信息，账号不存在时返回资源不存在错误。
   * <p>权限前置条件：{@code hasAuthority('user:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('user:list')")
  public Object user(String id) { // 读取指定账号、角色与邀请投递信息，账号不存在时返回资源不存在错误。
    EmailAccount account = accounts.byId(id);
    if (account == null) throw ApiException.missing();
    var invitation = accounts.invitationByUser(id);
    return obj("id", id, "email", account.email(), "displayName", account.displayName(), "status", account.status(),
        "verified", account.verifiedAt() != null, "roles", roles.roles(id), "version", account.version(),
        "deliveryStatus", invitation == null ? null : invitation.get("status"));
  }

  /**
   * 查询需要绑定邮箱的历史账号，并为列表结果补充已有角色信息。
   * <p>权限前置条件：{@code hasAuthority('user:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('user:update')")
  public Object legacy() { // 查询需要绑定邮箱的历史账号，并为列表结果补充已有角色信息。
    return obj("items", accounts.legacyUsers().stream().map(this::withRoles).toList());
  }

  /**
   * 将数据库用户行转换为 JSON，并附上该用户的角色编码列表。
   *
   * @param row 从数据库或输入读取的记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private Object withRoles(Map<String,Object> row) { // 将数据库用户行转换为 JSON，并附上该用户的角色编码列表。
    var result = MAPPER.valueToTree(row);
    ((com.fasterxml.jackson.databind.node.ObjectNode) result).set("roles", MAPPER.valueToTree(roles.roles((String)row.get("id"))));
    return result;
  }

  /**
   * 验证邮箱、显示名和操作原因，发起教师账号邀请，由生命周期服务维护账号状态。
   * <p>权限前置条件：{@code hasAuthority('teacher:create')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:create')")
  public Object createTeacher(JsonNode body, Action action) { // 验证邮箱、显示名和操作原因，发起教师账号邀请，由生命周期服务维护账号状态。
    fields(body,"email","displayName","reason");
    String name = name(string(body,"displayName"));
    return lifecycle.issueInvitation(null,string(body,"email"),name,"TEACHER",
        action.actor,reason(body),action.trace,action.source);
  }

  /**
   * 为历史账号发起邮箱绑定邀请，保留原用户 ID 和关联业务数据。
   * <p>权限前置条件：{@code hasAuthority('user:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('user:update')")
  public Object bindLegacy(String user, JsonNode body, Action action) { // 为历史账号发起邮箱绑定邀请，保留原用户 ID 和关联业务数据。
    fields(body,"email","reason","version");
    var account = accounts.byId(user);
    if (account == null) throw ApiException.missing();
    requireVersion(body, account.version());
    Object result = lifecycle.issueInvitation(user,string(body,"email"),null,"BIND",
        action.actor,reason(body),action.trace,action.source);
    accounts.bumpVersion(user);
    return result;
  }

  /**
   * 根据已有邀请重新执行投递，要求具备教师邀请及用户管理权限。
   * <p>权限前置条件：{@code hasAuthority('teacher:invite') and hasAuthority('user:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:invite') and hasAuthority('user:update')")
  public Object resend(String user, JsonNode body, Action action) { // 根据已有邀请重新执行投递，要求具备教师邀请及用户管理权限。
    fields(body,"reason","version");
    var account = accounts.byId(user);
    if (account == null) throw ApiException.missing();
    requireVersion(body, account.version());
    Object result = lifecycle.issueInvitation(user,null,null,null,action.actor,reason(body),action.trace,action.source);
    accounts.bumpVersion(user);
    return result;
  }

  /**
   * 锁定待激活账号并取消邀请；教师邀请同时撤销教师角色、删除占位账号并写入审计。
   * <p>权限前置条件：{@code hasAuthority('teacher:manage') and hasAuthority('user:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('teacher:manage') and hasAuthority('user:update')")
  @Transactional
  public void cancel(String user, JsonNode body, Action action) { // 锁定待激活账号并取消邀请。
    fields(body,"reason","version");
    var account = lock(user);
    requireVersion(body, account.version());
    var invitation = accounts.invitationByUser(user);
    if (!"PENDING_ACTIVATION".equals(account.status()) || invitation == null)
      throw ApiException.state("账号没有待处理邀请");
    accounts.removeInvitation(user);
    if ("TEACHER".equals(invitation.get("purpose"))) {
      roles.revoke(user,"TEACHER");
      accounts.revokeTokens(user);
      accounts.deleteAccount(user);
    } else {
      accounts.bumpVersion(user);
    }
    lifecycle.audit(action.actor,"INVITATION_CANCELLED",user,"PENDING","CANCELLED",reason(body),action.trace);
//    审计动作业务（日志）：谁在什么操作里调用了 audit
  }

  /**
   * 锁定账号后更新显示名，记录变更前后值和管理员操作原因。
   * <p>权限前置条件：{@code hasAuthority('user:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('user:update')")
  @Transactional
  public void renameUser(String user, JsonNode body, Action action) { // 锁定账号后更新显示名，记录变更前后值和管理员操作原因。
    fields(body,"displayName","reason","version");
    var account = lock(user);
    requireVersion(body, account.version());
    String name = name(string(body,"displayName"));
    accounts.renameUser(user,name);
    lifecycle.audit(action.actor,"USER_RENAMED",user,account.displayName(),name,reason(body),action.trace);
  }

  /**
   * 停用已启用账号并撤销令牌，检查仍有有效管理员后记录安全审计。
   * <p>权限前置条件：{@code hasAuthority('user:disable')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('user:disable')")
  @Transactional
  public void disable(String user, JsonNode body, Action action) { // 停用已启用账号并撤销令牌，检查仍有有效管理员后记录安全审计。
    fields(body,"reason","version");
    var account = lock(user);
    requireVersion(body, account.version());
    if (!account.enabled()) throw ApiException.state("仅可停用已启用账号");
    accounts.changeStatus(user,"DISABLED");
    accounts.revokeTokens(user);
    guardAdmin();
    lifecycle.audit(action.actor,"USER_DISABLED",user,account.status(),"DISABLED",reason(body),action.trace);
  }

  /**
   * 仅恢复已验证且仍有角色的停用账号，撤销旧凭证并记录状态变更。
   * <p>权限前置条件：{@code hasAuthority('user:enable')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('user:enable')")
  @Transactional
  public void enable(String user, JsonNode body, Action action) { // 仅恢复已验证且仍有角色的停用账号，撤销旧凭证并记录状态变更。
    fields(body,"reason","version");
    var account = lock(user);
    requireVersion(body, account.version());
    if (!"DISABLED".equals(account.status()) || account.verifiedAt() == null || roles.roles(user).isEmpty())
      throw ApiException.state("仅可恢复已验证且拥有角色的账号");
    accounts.changeStatus(user,"ENABLED");
    accounts.revokeTokens(user);
    lifecycle.audit(action.actor,"USER_ENABLED",user,account.status(),"ENABLED",reason(body),action.trace);
  }

  /**
   * 按提交的最终集合增删用户角色，阻止自增角色和超范围管理员授予，保留有效管理员并使目标用户旧登录失效。
   * <p>权限前置条件：{@code hasAuthority('role:assign')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('role:assign')")
  @Transactional
  public void assign(String user, JsonNode body, Action action) { // 按提交的最终集合增删用户角色，阻止自增角色和超范围管理员授予，保留有效管理员并使目标用户旧登录失效。
    fields(body,"roles","reason","version");
    var account = lock(user);
    requireVersion(body, account.version());
    if (account.verifiedAt() == null) throw ApiException.state("请先完成账号验证");
    Set<String> requested = values(body,"roles");
    require(!requested.isEmpty() && ROLES.containsAll(requested),"角色无效");
    var existing = roles.roles(user);
    if (action.actor.equals(user) && !existing.containsAll(requested)) throw escalation();
    for (String role : requested) {
      if (!existing.contains(role)) {
        if ("ADMIN".equals(role)) requireDelegable(roles.permissions(role));
        roles.grant(user,role);
      }
    }
    for (String role : existing) if (!requested.contains(role)) roles.revoke(user,role);
    guardAdmin();
    accounts.bumpVersion(user);
    accounts.revokeTokens(user);
    lifecycle.audit(action.actor,"USER_ROLES_CHANGED",user,existing.toString(),requested.toString(),reason(body),action.trace);
  }

  /**
   * 返回角色目录及每个角色当前绑定的权限编码，供管理端展示和编辑。
   * <p>权限前置条件：{@code hasAuthority('role:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('role:list')")
  public Object roles() { // 返回角色目录及每个角色当前绑定的权限编码，供管理端展示和编辑。
    return obj("items", accounts.roleCatalog().stream().map(role -> obj("code",role.get("code"),
        "name",role.get("name"),"version",role.get("version"),"permissions",roles.permissions((String) role.get("code")))).toList());
  }

  /**
   * 返回权限目录，附带名称、分类和说明，供管理端选择角色权限。
   * <p>权限前置条件：{@code hasAuthority('permission:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('permission:list')")
  public Object permissions() { // 返回权限目录，附带名称、分类和说明，供管理端选择角色权限。
    return obj("items", accounts.permissionCatalog().stream().map(permission -> {
      String code = (String) permission.get("code");
      return obj("code",code,"name",permission.get("name"),"category",code.split(":",2)[0],"description",permission.get("name"));
    }).toList());
  }

  /**
   * 在管理锁保护下修改角色显示名称，角色编码不变，并记录审计。
   * <p>权限前置条件：{@code hasAuthority('role:update')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('role:update')")
  @Transactional
  public void renameRole(String role, JsonNode body, Action action) { // 在管理锁保护下修改角色显示名称，角色编码不变，并记录审计。
    fields(body,"name","reason","version");
    accounts.lock(1);
    Map<String,Object> previous = roleRow(role);
    requireVersion(body, number(previous.get("version")));
    String name = name(string(body,"name"));
    accounts.renameRole(role,name);
    lifecycle.audit(action.actor,"ROLE_RENAMED",role,(String)previous.get("name"),name,reason(body),action.trace);
  }

  /**
   * 校验最终权限集合及新增权限的可授予范围，在事务内替换角色权限，保留必要管理能力并记录审计。
   * <p>权限前置条件：{@code hasAuthority('permission:assign')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('permission:assign')")
  @Transactional
  public void assignPermissions(String role, JsonNode body, Action action) { // 校验最终权限集合及新增权限的可授予范围，在事务内替换角色权限，保留必要管理能力并记录审计。
    fields(body,"permissions","reason","version");
    accounts.lock(1);
    require(ROLES.contains(role),"角色无效");
    requireVersion(body, number(roleRow(role).get("version")));
    var requested = values(body,"permissions");
    var known = accounts.permissionCatalog().stream().map(record -> record.get("code")).toList();
    require(known.containsAll(requested),"存在未知权限");
    var previous = roles.permissions(role);
    var additions = requested.stream().filter(permission -> !previous.contains(permission)).toList();
    if ("ADMIN".equals(role)) requireDelegable(additions);
    else if (additions.stream().anyMatch(permission -> !permission.startsWith(role.toLowerCase(java.util.Locale.ROOT) + ":")
        || Set.of("teacher:create","teacher:invite","teacher:manage").contains(permission)))
      throw escalation();
    accounts.clearPermissions(role);
    requested.forEach(permission -> accounts.addPermission(role,permission));
    accounts.bumpRoleVersion(role);
    guardAdmin();
    lifecycle.audit(action.actor,"ROLE_PERMISSIONS_CHANGED",role,previous.toString(),requested.toString(),reason(body),action.trace);
  }

  /**
   * 按分页偏移读取安全审计记录，要求具备系统日志读取权限。
   * <p>权限前置条件：{@code hasAuthority('system:log:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param page 从接口读取的页码
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('system:log:read')")
  public Object logs(int page) { // 按分页偏移读取安全审计记录，补充中文动作、操作人和可读变更值。
    Map<String,String> roleNames = new HashMap<>();
    accounts.roleCatalog().forEach(role -> roleNames.put(String.valueOf(role.get("code")), String.valueOf(role.get("name"))));
    Map<String,String> permissionNames = new HashMap<>();
    accounts.permissionCatalog().forEach(permission ->
        permissionNames.put(String.valueOf(permission.get("code")), String.valueOf(permission.get("name"))));
    List<Map<String,Object>> items = accounts.auditList(offset(page)).stream().map(row -> {
      Map<String,Object> item = new LinkedHashMap<>(row);
      String action = auditText(row.get("action"));
      item.put("actionLabel", auditActionLabel(action));
      item.put("actorName", auditActorName(row));
      item.put("targetLabel", auditTargetLabel(row));
      item.put("beforeLabel", auditValueLabel(row.get("before"), action, roleNames, permissionNames));
      item.put("afterLabel", auditValueLabel(row.get("after"), action, roleNames, permissionNames));
      item.put("occurredAtText", auditTimeText(row.get("occurredAt")));
      return item;
    }).toList();
    return obj("items", items, "page", page);
  }

  /**
   * 读取平台公告，或校验并保存公告内容；写入分支加管理锁并记录变更原因和前后值。
   * <p>权限前置条件：{@code hasAuthority('system:config:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('system:config:manage')")
  public Object settings() { // 读取平台公告，或校验并保存公告内容。
     return obj("announcement",accounts.setting(SETTING),"version",accounts.settingVersion(SETTING)); }

  /**
   * 读取平台公告，或校验并保存公告内容；写入分支加管理锁并记录变更原因和前后值。
   * <p>权限前置条件：{@code hasAuthority('system:config:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param action 包含操作者、追踪标识和来源的管理操作上下文
   */
  @PreAuthorize("hasAuthority('system:config:manage')")
  @Transactional
  public void settings(JsonNode body, Action action) { // 读取平台公告，或校验并保存公告内容。
    fields(body,"announcement","reason","version");
    String announcement = string(body,"announcement").strip();
    require(announcement.length() <= 500,"公告不能超过500个字符");
    accounts.lock(1);
    requireVersion(body, accounts.settingVersion(SETTING));
    String old = accounts.setting(SETTING);
    accounts.updateSetting(SETTING,announcement);
    lifecycle.audit(action.actor,"SETTINGS_CHANGED",SETTING,old,announcement,reason(body),action.trace);
  }

  /**
   * 先获取管理互斥锁，再锁定指定账号行，统一管理操作的锁顺序。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 处理得到的 {@code EmailAccount} 对象，供调用链后续步骤使用
   */
  /**
   * 核对请求携带的 version 与当前资源版本一致，不一致时返回版本冲突，防止旧页面覆盖新数据。
   *
   * @param body 请求正文，必须包含正整数 version
   * @param current 数据库中当前资源版本
   */
  private void requireVersion(JsonNode body, long current) { // 乐观锁版本校验。
    JsonNode expected = body.path("version");
    if (!expected.isIntegralNumber() || !expected.canConvertToLong())
      throw new ApiException(422, "VALIDATION_FAILED", "请求字段不合法：version");
    if (expected.asLong() != current)
      throw new ApiException(409, "VERSION_CONFLICT", "数据已变化，请刷新后重试");
  }

  /**
   * 从角色目录读取指定角色行，不存在时返回资源不存在。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 角色目录中的数据库行
   */
  private Map<String,Object> roleRow(String role) { // 读取角色目录行。
    return accounts.roleCatalog().stream().filter(record -> role.equals(record.get("code")))
        .findFirst().orElseThrow(ApiException::missing);
  }

  /**
   * 把数据库数值列安全转为 long。
   *
   * @param value 数据库返回的数值对象
   * @return 对应的 long 值
   */
  private long number(Object value) { // 数据库数值列转 long。
    return value instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(value));
  }

  private EmailAccount lock(String user) { // 先获取管理互斥锁，再锁定指定账号行，统一管理操作的锁顺序。
    accounts.lock(1);
    var account = accounts.lockUser(user);
    if (account == null) throw ApiException.missing();
    return account;
  }

  /**
   * 检查数据库中至少保留一名已启用、已验证且具备必要管理权限的管理员，否则拒绝当前变更。
   */
  private void guardAdmin() { // 检查数据库中至少保留一名已启用、已验证且具备必要管理权限的管理员，否则拒绝当前变更。
    if (accounts.effectiveAdmins() == 0) throw ApiException.state("必须保留至少一名有效管理员和必要的管理权限");
  }

  /**
   * 检查拟授予的权限均包含在操作者当前有效权限中，避免授予超出自身范围的管理员能力。
   *
   * @param permissions 角色权限服务或待处理权限集合
   */
  private void requireDelegable(List<String> permissions) { // 检查拟授予的权限均包含在操作者当前有效权限中，避免授予超出自身范围的管理员能力。
    var current = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    var effective = current.getAuthorities().stream().map(authority -> authority.getAuthority()).toList();
    if (!effective.containsAll(permissions)) throw escalation();
  }

  /**
   * 校验 JSON 数组大小及元素格式，并转为保持提交顺序的去重字符串集合。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private Set<String> values(JsonNode body, String key) { // 校验 JSON 数组大小及元素格式，并转为保持提交顺序的去重字符串集合。
    require(body.path(key).isArray() && body.path(key).size() <= 128, "请求集合无效");
    Set<String> values = new LinkedHashSet<>();
    body.path(key).forEach(value -> {
      require(value.isTextual() && value.asText().length() <= 80, "请求集合无效");
      values.add(value.asText());
    });
    return values;
  }

  /**
   * 校验页码范围并按每页 50 条计算数据库偏移量。
   *
   * @param page 从接口读取的页码
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private int offset(int page) { // 校验页码范围并按每页 50 条计算数据库偏移量。
    require(page >= 0 && page <= 10000,"页码无效");
    return page * 50;
  }

  /**
   * 读取并校验 1 至 250 字符的操作原因，供安全审计使用。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String reason(JsonNode body) { // 读取并校验 1 至 250 字符的操作原因，供安全审计使用。
    String reason = string(body,"reason").strip();
    require(!reason.isEmpty() && reason.length() <= 250,"填写1～250字符的操作原因");
    return reason;
  }

  /**
   * 构造超范围授予角色或权限的 403 业务异常。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private ApiException escalation() { // 构造超范围授予角色或权限的 403 业务异常。
    return new ApiException(403,"FORBIDDEN","不能授予超出当前授权范围的角色或权限");
  }

  /**
   * 将安全审计中的英文动作编码翻译成管理端可读的中文名称。
   *
   * @param action 记录到安全审计中的管理动作编码
   * @return 管理端展示用的中文动作名称
   */
  private String auditActionLabel(String action) { // 把审计动作编码翻译成中文，避免管理界面直接显示英文常量。
    return switch (action) {
      case "ADMIN_BOOTSTRAPPED" -> "初始化管理员账号";
      case "ACCOUNT_ACTIVATED" -> "账号激活";
      case "TEACHER_CREATED" -> "发放老师账号";
      case "INVITATION_ISSUED" -> "发出账号邀请";
      case "INVITATION_DELIVERY" -> "发送邀请邮件";
      case "EMAIL_CHANGED" -> "修改绑定邮箱";
      case "INVITATION_CANCELLED" -> "取消账号邀请";
      case "USER_RENAMED" -> "修改用户姓名";
      case "USER_DISABLED" -> "停用账号";
      case "USER_ENABLED" -> "恢复账号";
      case "USER_ROLES_CHANGED" -> "调整用户角色";
      case "ROLE_RENAMED" -> "修改角色名称";
      case "ROLE_PERMISSIONS_CHANGED" -> "调整角色权限";
      case "SETTINGS_CHANGED" -> "修改平台配置";
      default -> "其他管理操作";
    };
  }

  /**
   * 解析操作人展示名称，优先使用账号显示名，其次区分系统初始化与已不存在的账号。
   *
   * @param row 数据库查询返回的审计记录字段
   * @return 管理端展示用的操作人名称
   */
  private String auditActorName(Map<String,Object> row) { // 操作人优先显示中文姓名，不再直接露出用户编号。
    String name = auditText(row.get("actorName"));
    if (!name.isEmpty()) return name;
    return row.get("actorId") == null ? "系统初始化" : "未知用户";
  }

  /**
   * 解析操作对象展示名称，支持用户、角色和平台配置键三类审计对象。
   *
   * @param row 数据库查询返回的审计记录字段
   * @return 管理端展示用的操作对象名称
   */
  private String auditTargetLabel(Map<String,Object> row) { // 把对象编号或英文配置键换成可读名称。
    String name = auditText(row.get("targetName"));
    if (!name.isEmpty()) return name;
    String roleName = auditText(row.get("targetRoleName"));
    if (!roleName.isEmpty()) return roleName;
    if ("platform.announcement".equals(auditText(row.get("target")))) return "平台公告";
    return "未知对象";
  }

  /**
   * 把审计记录中的变更前值/变更后值转换为中文或角色权限名称，保留普通文本原样。
   *
   * @param value 数据库中的原始前后值
   * @param action 当前记录的动作编码，用于区分子状态文案
   * @param roleNames 角色编码到中文名的映射
   * @param permissionNames 权限编码到中文名的映射
   * @return 管理端展示用的中文值
   */
  private String auditValueLabel(Object value, String action, Map<String,String> roleNames,
      Map<String,String> permissionNames) { // 将枚举、角色和权限列表转成中文，空值统一显示为“空”。
    String raw = auditText(value);
    if (raw.isEmpty()) return "空";
    String trimmed = raw.trim();
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
      String inner = trimmed.substring(1, trimmed.length() - 1).trim();
      if (inner.isEmpty()) return "无";
      List<String> parts = new ArrayList<>();
      for (String token : inner.split(",")) {
        String item = token.trim();
        if (!item.isEmpty()) parts.add(auditTokenLabel(item, action, roleNames, permissionNames));
      }
      return parts.isEmpty() ? "无" : String.join("、", parts);
    }
    return auditTokenLabel(trimmed, action, roleNames, permissionNames);
  }

  /**
   * 翻译单个审计字段值：角色、权限、账号/邀请状态分别映射成中文。
   *
   * @param token 待翻译的单个值
   * @param action 当前记录的动作编码
   * @param roleNames 角色中文名映射
   * @param permissionNames 权限中文名映射
   * @return 翻译后的中文文本，未知值保持原样
   */
  private String auditTokenLabel(String token, String action, Map<String,String> roleNames,
      Map<String,String> permissionNames) { // 翻译角色、权限和状态枚举。
    if (roleNames.containsKey(token)) return roleNames.get(token);
    if (permissionNames.containsKey(token)) return permissionNames.get(token);
    return switch (token) {
      case "PENDING_ACTIVATION" -> "待激活";
      case "ENABLED" -> "已启用";
      case "DISABLED" -> "已停用";
      case "PENDING" -> switch (action) {
        case "TEACHER_CREATED", "INVITATION_DELIVERY", "INVITATION_CANCELLED" -> "待发送";
        default -> "待处理";
      };
      case "SENT" -> "已发送";
      case "FAILED" -> "发送失败";
      case "CANCELLED" -> "已取消";
      default -> token;
    };
  }

  /**
   * 将数据库时间或毫秒时间戳格式化为“年-月-日 时:分:秒”，便于管理界面直接阅读。
   *
   * @param value 数据库时间字段的原始值
   * @return 可读时间文本；无法识别时退回原值文本
   */
  private String auditTimeText(Object value) { // 统一把审计时间转成可读格式。
    if (value == null) return "";
    DateTimeFormatter format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime().format(format);
    if (value instanceof LocalDateTime localDateTime) return localDateTime.format(format);
    if (value instanceof java.util.Date date) return Instant.ofEpochMilli(date.getTime()).atZone(ZONE).format(format);
    if (value instanceof Number number) return Instant.ofEpochMilli(number.longValue()).atZone(ZONE).format(format);
    return value.toString();
  }

  /**
   * 空安全地把审计字段转为字符串，null 返回空串。
   *
   * @param value 原始字段值
   * @return 字符串值或空串
   */
  private String auditText(Object value) { // 空安全转字符串。
    return value == null ? "" : value.toString();
  }
}
