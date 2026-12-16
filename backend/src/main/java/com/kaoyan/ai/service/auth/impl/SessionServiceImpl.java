/**
 * 文件说明：请求会话辅助服务，提取当前用户和角色，提供 CSRF 令牌并处理兼容会话相关操作。
 */
package com.kaoyan.ai.service.auth.impl;

import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.auth.JwtService;
import com.kaoyan.ai.service.auth.PermissionService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import jakarta.servlet.http.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 请求会话辅助服务，提取当前用户和角色，提供 CSRF 令牌并处理兼容会话相关操作。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code UserAccountRepository accounts}；{@code JwtService jwt}；{@code PermissionService permissions}；{@code BCryptPasswordEncoder encoder}。</p>
 */
@Service("sessionService")
public class SessionServiceImpl implements SessionService {
  private final UserAccountRepository accounts;
  private final JwtService jwt;
  private final PermissionService permissions;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);

  /**
   * 创建SessionService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param accounts 账号查询或持久化依赖
   * @param jwt JWT 与刷新会话管理服务
   * @param permissions 角色权限服务或待处理权限集合
   */
  public SessionServiceImpl(UserAccountRepository accounts, JwtService jwt, PermissionService permissions) { // 初始化SessionService，保存依赖或初始数据。
    this.accounts = accounts;
    this.jwt = jwt; this.permissions=permissions;
  }

  /**
   * 从 HTTP Session 读取或建立 CSRF 令牌，供前端在后续写请求的约定请求头中提交。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String csrf(HttpServletRequest r) { // 从 HTTP Session 读取或建立 CSRF 令牌，供前端在后续写请求的约定请求头中提交。
    HttpSession s = r.getSession(true);
    String token = (String) s.getAttribute("csrf");
    if (token == null) {
      token = id() + id();
      s.setAttribute("csrf", token);
    }
    return token;
  }

  /**
   * 从当前请求的安全身份或兼容会话提取用户 ID，缺少有效身份时拒绝访问。
   * <p>业务拒绝：UNAUTHENTICATED：请先登录。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String user(HttpServletRequest r) { // 从当前请求的安全身份或兼容会话提取用户 ID，缺少有效身份时拒绝访问。
    var identity = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    if (identity != null && identity.getPrincipal() instanceof com.kaoyan.ai.security.RequestIdentity principal) return principal.userId();
    var token = jwt.token(r);
    if (token.isPresent()) return jwt.verify(token.get()).getSubject();
    HttpSession s = r.getSession(false);
    if (s == null || s.getAttribute("userId") == null)
      throw new ApiException(401, "UNAUTHENTICATED", "请先登录");
    return (String) s.getAttribute("userId");
  }

  /**
   * 读取当前请求的工作空间角色，供业务层按当前身份处理请求。
   * <p>业务拒绝：UNAUTHENTICATED：请重新登录。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String role(HttpServletRequest r) { // 读取当前请求的工作空间角色，供业务层按当前身份处理请求。
    var identity = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    if (identity != null && identity.getPrincipal() instanceof com.kaoyan.ai.security.RequestIdentity principal) return principal.role();
    throw new ApiException(401,"UNAUTHENTICATED","请重新登录");
  }

  /**
   * 执行兼容登录流程并建立当前用户会话，处理凭据校验及 CSRF 状态。
   * <p>业务拒绝：RATE_LIMITED：登录尝试过多，请稍后重试；INVALID_CREDENTIALS：账号或密码错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param password 待验证或加密的口令，禁止记录原文
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode login(HttpServletRequest r, String name, String password) { // 执行兼容登录流程并建立当前用户会话，处理凭据校验及 CSRF 状态。
    HttpSession session = r.getSession(true);
    long now = System.currentTimeMillis();
    Object until = session.getAttribute("loginWindowUntil");
    if (until == null || (long) until < now) {
      session.setAttribute("loginWindowUntil", now + 60000);
      session.setAttribute("loginFailures", 0);
    }
    int attempts =
        session.getAttribute("loginFailures") == null
            ? 0
            : (int) session.getAttribute("loginFailures");
    if (attempts >= 10) throw new ApiException(429, "RATE_LIMITED", "登录尝试过多，请稍后重试");
    var account = accounts.findByLoginName(name);
    if (account.isEmpty() || !encoder.matches(password, account.get().passwordHash())) {
      session.setAttribute("loginFailures", attempts + 1);
      throw new ApiException(401, "INVALID_CREDENTIALS", "账号或密码错误");
    }
    permissions.requireRole(account.get().id(),"STUDENT");
    r.changeSessionId();
    session.removeAttribute("csrf");
    session.setAttribute("loginFailures", 0);
    String uid = account.get().id();
    session.setAttribute("userId", uid);
    session.setAttribute("activeRole", "STUDENT");
    return obj(
        "id",
        uid,
        "loginName",
        account.get().loginName(),
        "displayName",
        account.get().displayName());
  }

  /**
   * 撤销认证凭证并结束兼容会话，清理浏览器认证状态。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   */
  public void logout(HttpServletRequest r) { // 撤销认证凭证并结束兼容会话，清理浏览器认证状态。
    HttpSession s = r.getSession(false);
    if (s != null) s.invalidate();
  }
}
