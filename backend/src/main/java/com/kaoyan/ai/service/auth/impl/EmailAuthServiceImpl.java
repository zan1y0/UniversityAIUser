/**
 * 文件说明：邮箱注册登录服务，验证密码、默认分配学生角色，选择或切换已授予角色并建立 JWT 或兼容会话。
 */
package com.kaoyan.ai.service.auth.impl;

import com.kaoyan.ai.service.auth.EmailAuthService;
import com.kaoyan.ai.service.auth.EmailVerificationService;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;
import com.kaoyan.ai.service.auth.SessionService;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.service.auth.AccountInputs.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import com.kaoyan.ai.repository.record.RecordRepository;
import jakarta.servlet.http.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 邮箱注册登录服务，验证密码、默认分配学生角色，选择或切换已授予角色并建立 JWT 或兼容会话。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code IdentityMapper accounts}；{@code RbacMapper roles}；{@code PermissionService permissions}；{@code JwtService jwt}；{@code SessionService sessions}；{@code AuthenticationManager manager}；{@code EmailVerificationService verification}；{@code RecordRepository records}；{@code BCryptPasswordEncoder encoder}；{@code Map<String, Window> attempts}。</p>
 */
@Service("emailAuthService")
public class EmailAuthServiceImpl implements EmailAuthService {
  private final IdentityMapper accounts;
  private final RbacMapper roles;
  private final PermissionService permissions;
  private final JwtService jwt;
  private final SessionService sessions;
  private final AuthenticationManager manager;
  private final EmailVerificationService verification;
  private final RecordRepository records;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
  private final Map<String, Window> attempts = new HashMap<>();
  /**
   * 登录来源限流窗口，记录截止时间和窗口内尝试次数。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param until 调用方传入的 {@code until}（类型 {@code long}），参与本方法说明的处理流程
   * @param count 调用方传入的 {@code count}（类型 {@code int}），参与本方法说明的处理流程
   */
  private record Window(long until, int count) {}

  /**
   * 创建EmailAuthService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param accounts 账号查询或持久化依赖
   * @param roles 用户角色持久化或角色集合
   * @param permissions 角色权限服务或待处理权限集合
   * @param jwt JWT 与刷新会话管理服务
   * @param sessions 请求身份和会话辅助服务
   * @param manager Spring Security 账号密码认证管理器
   * @param verification 邮箱验证码业务服务
   * @param records 通用 JSON 业务记录仓储
   */
  public EmailAuthServiceImpl(IdentityMapper accounts, RbacMapper roles, PermissionService permissions, JwtService jwt,
      SessionService sessions, AuthenticationManager manager, EmailVerificationService verification, RecordRepository records) { // 初始化EmailAuthService，保存依赖或初始数据。
    this.accounts = accounts;
    this.roles = roles;
    this.permissions = permissions;
    this.jwt = jwt;
    this.sessions = sessions;
    this.manager = manager;
    this.verification = verification;
    this.records = records;
  }

  /**
   * 校验登录字段并限制来源尝试次数，通过密码认证后按 ADMIN、TEACHER、STUDENT 顺序选择已授予角色建立登录。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @param legacySession 是否使用兼容 HTTP Session 建立身份
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public ObjectNode login(JsonNode body, HttpServletRequest request, HttpServletResponse response, boolean legacySession) { // 校验登录字段并限制来源尝试次数，通过密码认证后按 ADMIN、TEACHER、STUDENT 顺序选择已授予角色建立登录。
    String source = request.getRemoteAddr();
    throttle(source);
    try {
      fields(body, "email", "password");
      String mailbox = email(string(body, "email"));
      EmailAccount account = authenticate(mailbox, credential(body, "password"));
      var granted = roles.roles(account.id());
      String role = List.of("ADMIN","TEACHER","STUDENT").stream().filter(granted::contains).findFirst()
          .orElseThrow(EmailAuthServiceImpl::invalid);
      ObjectNode result = establish(account, role, request, response, legacySession);
      clearFailures(source);
      return result;
    } catch (ApiException e) {
      // 只统计凭据校验失败；正常登录不消耗额度，避免连续切换账号几次就被 429。
      if (e.status() == 401) recordFailure(source);
      throw e;
    }
  }

  /**
   * 校验协议、邮箱验证码和口令，创建已验证账号，默认授予 STUDENT，初始化资料并签发登录凭证。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：ACCOUNT_EXISTS：该邮箱已被占用。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(noRollbackFor = EmailVerificationService.InvalidCode.class)
  public ObjectNode register(JsonNode body, HttpServletRequest request, HttpServletResponse response) { // 校验协议、邮箱验证码和口令，创建已验证账号，默认授予 STUDENT，初始化资料并签发登录凭证。
    fields(body, "email", "code", "password", "confirmPassword", "displayName", "acceptedTerms");
    require(body.path("acceptedTerms").isBoolean() && body.path("acceptedTerms").booleanValue(), "请阅读并同意用户协议");
    String mailbox = email(string(body, "email"));
    String name = name(string(body, "displayName"));
    String password = password(body);
    if (accounts.byEmail(mailbox) != null)
      throw new ApiException(409, "ACCOUNT_EXISTS", "该邮箱已被占用");
    verification.consume(EmailVerificationService.Purpose.REGISTER, mailbox, "", string(body, "code"));
    String user = id();
    insert(user, mailbox, name, encoder.encode(password), "ENABLED", true, true);
    roles.grant(user, "STUDENT");
    createProfile(user, mailbox, name);
    return establish(accounts.byId(user), "STUDENT", request, response, false);
  }

  /**
   * 创建邮箱账号，将唯一约束冲突转换为邮箱已占用错误，避免向调用方暴露数据库异常。
   * <p>业务拒绝：ACCOUNT_EXISTS：该邮箱已被占用。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param hash 已计算的口令或令牌摘要
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param verified 是否已完成邮箱验证
   * @param terms 是否已接受用户协议
   */
  public void insert(String id, String email, String name, String hash, String status, boolean verified, boolean terms) { // 创建邮箱账号，将唯一约束冲突转换为邮箱已占用错误，避免向调用方暴露数据库异常。
    try {
      accounts.insertAccount(id, email, name, hash, status, verified, terms);
    } catch (DuplicateKeyException e) {
      throw new ApiException(409, "ACCOUNT_EXISTS", "该邮箱已被占用");
    }
  }

  /**
   * 为新用户建立初始学习资料，使用尚未填写的专业、默认时区与学习时长等初始值。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @param name 当前操作使用的字段名、模型名或展示名称
   */
  public void createProfile(String id, String email, String name) { // 为新用户建立初始学习资料，使用尚未填写的专业、默认时区与学习时长等初始值。
    records.create("profiles", id, id, obj("user", obj("id", id, "loginName", email, "displayName", name),
        "undergraduateMajor", "尚未填写", "targetProgramId", null, "targetDate", null, "dailyMinutes", 120,
        "timezone", "Asia/Shanghai", "baseline", arr(), "activePlanId", null, "version", 1));
  }

  /**
   * 锁定当前账号并确认目标角色已授予，再撤销当前身份并按目标工作空间重新签发凭证。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public ObjectNode switchRole(JsonNode body, HttpServletRequest request, HttpServletResponse response) { // 锁定当前账号并确认目标角色已授予，再撤销当前身份并按目标工作空间重新签发凭证。
    fields(body, "workspace");
    String user = sessions.user(request);
    String workspace = string(body, "workspace");
    EmailAccount account = accounts.lockUser(user);
    if (account == null || !account.enabled()) throw invalid();
    permissions.requireRole(user, workspace);
    return establish(account, workspace, request, response, false);
  }

  /**
   * 根据当前认证用户与当前角色返回账号信息、全部可选角色及当前角色的权限列表。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode current(HttpServletRequest request) { // 根据当前认证用户与当前角色返回账号信息、全部可选角色及当前角色的权限列表。
    return view(accounts.byId(sessions.user(request)), sessions.role(request));
  }

  /**
   * 通过 AuthenticationManager 校验邮箱和口令，再锁定账号复核邮箱、状态及口令，统一拒绝无效凭据。
   *
   * @param mailbox 规范化后的邮箱地址
   * @param password 待验证或加密的口令，禁止记录原文
   * @return 处理得到的 {@code EmailAccount} 对象，供调用链后续步骤使用
   */
  public EmailAccount authenticate(String mailbox, String password) { // 通过 AuthenticationManager 校验邮箱和口令，再锁定账号复核邮箱、状态及口令，统一拒绝无效凭据。
    try {
      String user = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(mailbox, password)).getName();
      var account = accounts.lockUser(user);
      if (account == null || !mailbox.equals(account.email())) throw invalid();
      verifyPassword(account, password);
      return account;
    } catch (AuthenticationException e) {
      throw invalid();
    }
  }

  /**
   * 核对账号可用性及 BCrypt 口令匹配，不通过时抛出统一认证错误。
   *
   * @param account 从数据库读取的账号记录
   * @param password 待验证或加密的口令，禁止记录原文
   */
  public void verifyPassword(EmailAccount account, String password) { // 核对账号可用性及 BCrypt 口令匹配，不通过时抛出统一认证错误。
    if (account == null || !account.enabled() || !encoder.matches(password, account.passwordHash())) throw invalid();
  }

  /**
   * 使用 BCrypt 强度 12 对明文口令生成哈希，供新建及修改口令持久化使用。
   *
   * @param password 待验证或加密的口令，禁止记录原文
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String hash(String password) { // 使用 BCrypt 强度 12 对明文口令生成哈希，供新建及修改口令持久化使用。
     return encoder.encode(password); }

  /**
   * 检查当前账号密码格式与 BCrypt 匹配结果，返回布尔值供生命周期流程选择分支。
   *
   * @param account 从数据库读取的账号记录
   * @param password 待验证或加密的口令，禁止记录原文
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean matchesStored(EmailAccount account, String password) { // 检查当前账号密码格式与 BCrypt 匹配结果，返回布尔值供生命周期流程选择分支。
    return account != null && account.passwordHash().startsWith("$2") && encoder.matches(password, account.passwordHash());
  }

  /**
   * 兼容校验原账号或旧教师凭据的密码哈希，支持历史账号绑定和迁移验证。
   *
   * @param account 从数据库读取的账号记录
   * @param password 待验证或加密的口令，禁止记录原文
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean matchesLegacy(EmailAccount account, String password) { // 兼容校验原账号或旧教师凭据的密码哈希，支持历史账号绑定和迁移验证。
    String teacherHash = accounts.legacyTeacherHash(account.id());
    return (account.passwordHash().startsWith("$2") && encoder.matches(password, account.passwordHash()))
        || (teacherHash != null && encoder.matches(password, teacherHash));
  }

  /**
   * 撤销当前凭证并更新 Session ID 和 CSRF 状态，按需要创建 JWT 或兼容 Session，返回当前身份视图。
   *
   * @param account 从数据库读取的账号记录
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param response 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @param legacySession 是否使用兼容 HTTP Session 建立身份
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode establish(EmailAccount account, String role, HttpServletRequest request,
      HttpServletResponse response, boolean legacySession) { // 撤销当前凭证并更新 Session ID 和 CSRF 状态，按需要创建 JWT 或兼容 Session，返回当前身份视图。
    try {
      if (legacySession) jwt.revoke(request, response);
      else jwt.revokeActive(request);
    } catch (ApiException e) {
      if (e.status() != 401) throw e;
      if (legacySession) jwt.clear(response);
    }
    var session = request.getSession(true);
    request.changeSessionId();
    session.removeAttribute("csrf");
    session.removeAttribute("userId");
    session.removeAttribute("activeRole");
    session.removeAttribute("authVersion");
    if (legacySession) {
      session.setAttribute("userId", account.id());
      session.setAttribute("activeRole", role);
      session.setAttribute("authVersion", account.authVersion());
    } else {
      jwt.issue(account.id(), role, account.authVersion(), response);
    }
    return view(account, role);
  }

  /**
   * 构造对外身份响应，仅返回账号展示字段、已授予角色和当前角色权限，不返回密码哈希。
   *
   * @param account 从数据库读取的账号记录
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode view(EmailAccount account, String role) { // 构造对外身份响应，仅返回账号展示字段、已授予角色和当前角色权限，不返回密码哈希。
    if (account == null || !account.enabled()) throw invalid();
    return obj("id", account.id(), "email", account.email(), "displayName", account.displayName(),
        "activeRole", role, "roles", roles.roles(account.id()), "permissions", permissions.permissions(role));
  }

  /** 同一来源每分钟允许的登录失败次数；成功登录不计入，误触阈值明显降低。 */
  private static final int MAX_LOGIN_FAILURES = 20;

  /**
   * 按请求来源检查一分钟登录失败窗口，超过限制时返回 429，并清理过期来源记录。
   * <p>业务拒绝：RATE_LIMITED：登录尝试过多，请稍后重试。</p>
   *
   * @param source 请求来源、数据来源或推理来源标识
   */
  private synchronized void throttle(String source) { // 检查来源失败窗口是否已超限。
    long now = System.currentTimeMillis();
    attempts.entrySet().removeIf(entry -> entry.getValue().until() <= now);
    Window window = attempts.get(source);
    if ((window != null && window.count() >= MAX_LOGIN_FAILURES)
        || (window == null && attempts.size() >= 10000))
      throw new ApiException(429, "RATE_LIMITED", "登录尝试过多，请稍后重试");
  }

  /**
   * 记录一次登录失败；窗口首次出现时从当前时刻起算 60 秒。
   *
   * @param source 请求来源地址
   */
  private synchronized void recordFailure(String source) { // 累加来源失败次数。
    long now = System.currentTimeMillis();
    attempts.entrySet().removeIf(entry -> entry.getValue().until() <= now);
    Window window = attempts.get(source);
    long until = window == null ? now + 60000 : window.until();
    int count = window == null ? 1 : window.count() + 1;
    attempts.put(source, new Window(until, count));
  }

  /**
   * 登录成功后清除该来源的失败计数。
   *
   * @param source 请求来源地址
   */
  private synchronized void clearFailures(String source) { // 清除来源失败计数。
    attempts.remove(source);
  }

  /**
   * 生成统一的邮箱密码或账号不可用错误，避免区分暴露账号是否存在。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private static ApiException invalid() { // 生成统一的邮箱密码或账号不可用错误，避免区分暴露账号是否存在。
    return new ApiException(401, "INVALID_CREDENTIALS", "邮箱或密码错误，或账号尚不可用");
  }
}
