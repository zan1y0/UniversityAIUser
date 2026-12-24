/**
 * 文件说明：请求身份过滤器，验证 JWT 或兼容 Session，实时检查账号和角色权限并建立 Spring Security 上下文。
 */
package com.kaoyan.ai.security;

import static com.kaoyan.ai.common.util.Jsons.id;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.auth.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 仅在SecurityFilterChain中运行，将已校验的JWT/旧会话转为Spring Security身份。
 * 请求身份过滤器，验证 JWT 或兼容 Session，实时检查账号和角色权限并建立 Spring Security 上下文。
 * <p>主要协作依赖：{@code JwtService jwt}；{@code PermissionService permissions}。</p>
 */
public class SessionFilter extends OncePerRequestFilter {
  public static final Set<String> PUBLIC = Set.of("/api/v1/session/csrf", "/api/v1/session/login", "/api/v1/auth/login",
      "/api/v1/auth/register", "/api/v1/auth/email/code", "/api/v1/auth/password/reset",
      "/api/v1/auth/invitation/check", "/api/v1/auth/invitation/activate",
      "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/session/logout",
      // 传输加密握手不返回用户数据，客户端需在登录前获取令牌，因此保持公开。
      "/api/v1/security/handshake");
  /**
   * 去掉应用上下文前缀，得到供公开接口判断和安全规则使用的请求路径。
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String path(HttpServletRequest request) { // 去掉应用上下文前缀，得到供公开接口判断和安全规则使用的请求路径。
    return request.getRequestURI().substring(request.getContextPath().length());
  }
  private final JwtService jwt;
  private final PermissionService permissions;
  /**
   * 创建SessionFilter实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param jwt JWT 与刷新会话管理服务
   * @param permissions 角色权限服务或待处理权限集合
   */
  public SessionFilter(JwtService jwt,PermissionService permissions) { // 初始化SessionFilter，保存依赖或初始数据。
     this.jwt=jwt;this.permissions=permissions; }
  /**
   * 跳过公开接口和 OPTIONS；验证 JWT 或兼容会话，再查库核对账号、版本及角色，建立当前请求认证上下文。
   * <p>业务拒绝：UNAUTHENTICATED：请先登录。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param w 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @param chain 后续 Servlet 安全过滤器链
   * @throws ServletException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
//   *拦截请求，验证 JWT，加载角色和权限
  // 【答辩】每个 /api/v1 请求先走这里：取 JWT/Session -> 验签 -> 查库校验账号/角色/authVersion -> 写入 SecurityContext。
  protected void doFilterInternal(HttpServletRequest r,HttpServletResponse w,FilterChain chain) throws ServletException,IOException { // 跳过公开接口和 OPTIONS。
    String traceId=id();
    r.setAttribute("traceId",traceId);
    // 写入 MDC 后，本次请求内的每条日志都会带同一个 traceId；线程归还前必须清理，否则线程复用会串号。
    //生成 traceId，写入和清理 MDC
    MDC.put("traceId",traceId);
    boolean publicRoute = PUBLIC.contains(path(r));
    try {
      if(path(r).startsWith("/api/v1/") && !publicRoute && !r.getMethod().equals("OPTIONS")) {
        String user = null, role = null;
        Object version = null;
        org.springframework.security.oauth2.jwt.Jwt verifiedJwt = null;
        var token=jwt.token(r);
        if(token.isPresent()) {
          var verified=jwt.verify(token.get()); user=verified.getSubject();
          verifiedJwt = verified;
          role = verified.getClaimAsString("activeRole");
          version = verified.getClaims().get("authVersion");
        } else {
          var session=r.getSession(false);
          if(session!=null) { user=(String)session.getAttribute("userId");
            if(session.getAttribute("activeRole") instanceof String selected)role=selected;
            version = session.getAttribute("authVersion"); }
        }
        if(user==null)throw new ApiException(401,"UNAUTHENTICATED","请先登录");
        var granted = permissions.validate(user, role, version);
        if (verifiedJwt != null) jwt.touch(verifiedJwt);
        var authorities=new ArrayList<SimpleGrantedAuthority>();
        authorities.add(new SimpleGrantedAuthority("ROLE_"+role));
        granted.forEach(p->authorities.add(new SimpleGrantedAuthority(p)));
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(new RequestIdentity(user,role),null,authorities));
        SecurityContextHolder.setContext(context);
      }
      chain.doFilter(r,w);
    } catch(ApiException e) { SecurityErrors.write(r,w,e.status(),e.code(),e.getMessage()); }
    finally { MDC.remove("traceId"); }
  }
}
