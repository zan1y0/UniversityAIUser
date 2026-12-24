/**
 * 文件说明：Spring Security 配置，装配账号密码认证、BCrypt、CSRF、跨域、过滤器及 URL 和方法授权规则。
 */
package com.kaoyan.ai.config;

import com.kaoyan.ai.security.SecurityErrors;
import com.kaoyan.ai.security.SessionCsrfTokenRepository;
import com.kaoyan.ai.security.SessionFilter;
import com.kaoyan.ai.service.auth.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;
import org.springframework.web.cors.*;

/**
 * Spring Security 配置，装配账号密码认证、BCrypt、CSRF、跨域、过滤器及 URL 和方法授权规则。
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfiguration {
  /**
   * 创建邮箱账号加载器：按邮箱查库，拒绝不存在或停用账号，并为密码认证提供用户标识和密码哈希。
   *
   * @param accounts 账号查询或持久化依赖
   * @return 处理得到的 {@code org.springframework.security.core.userdetails.UserDetailsService} 对象，供调用链后续步骤使用
   */
  @Bean org.springframework.security.core.userdetails.UserDetailsService userDetails(
      com.kaoyan.ai.mapper.auth.IdentityMapper accounts) { // 创建邮箱账号加载器：按邮箱查库，拒绝不存在或停用账号，并为密码认证提供用户标识和密码哈希。
    return login -> {
      var account = accounts.byEmail(login);
      if (account == null || !account.enabled())
        throw new org.springframework.security.core.userdetails.UsernameNotFoundException("邮箱或密码错误");
      return org.springframework.security.core.userdetails.User.withUsername(account.id())
          .password(account.passwordHash()).authorities("ACCOUNT").build();
    };
  }
  /**
   * 装配基于 DaoAuthenticationProvider 的账号密码认证器，使用 BCrypt 强度 12 校验密码。
   *
   * @param userDetails 账号加载服务，为密码认证器提供账号与哈希
   * @return 处理得到的 {@code org.springframework.security.authentication.AuthenticationManager} 对象，供调用链后续步骤使用
   */
  @Bean org.springframework.security.authentication.AuthenticationManager authenticationManager(
      org.springframework.security.core.userdetails.UserDetailsService userDetails) { // 装配基于 DaoAuthenticationProvider 的账号密码认证器，使用 BCrypt 强度 12 校验密码。
    var provider=new org.springframework.security.authentication.dao.DaoAuthenticationProvider();
    provider.setUserDetailsService(userDetails);
    provider.setPasswordEncoder(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12));
    return new org.springframework.security.authentication.ProviderManager(provider);
  }
  /**
   * 构建 HTTP 安全过滤器链，配置跨域、CSRF、身份过滤器、URL 角色权限规则及统一 401/403 响应。
   *
   * @param http Spring Security HTTP 安全配置构建器
   * @param jwt JWT 与刷新会话管理服务
   * @param permissions 角色权限服务或待处理权限集合
   * @param environment Spring 当前运行环境及激活配置
   * @param origins 允许跨域访问的前端来源列表
   * @return 处理得到的 {@code SecurityFilterChain} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   * 配置 HTTP 接口访问权限
   */
  // 【答辩】安全策略总入口：这里配置 CORS 白名单、CSRF（/api/v1 下非 GET）、
  // JWT 过滤器、URL 角色规则（admin/teacher/teaching/student 权限）和统一 401/403。
  @Bean SecurityFilterChain security(HttpSecurity http,JwtService jwt,PermissionService permissions,
      org.springframework.core.env.Environment environment,
      @Value("${app.cors.allowed-origins}") String origins) throws Exception { // 构建 HTTP 安全过滤器链，配置跨域、CSRF、身份过滤器、URL 角色权限规则及统一 401/403 响应。
    if (environment.matchesProfiles("prod"))
      http.requiresChannel(channel -> channel.anyRequest().requiresSecure());
    var cors=new CorsConfiguration();cors.setAllowedOrigins(List.of(origins.split(",")));
    cors.setAllowedMethods(List.of("GET","HEAD","POST","PUT","PATCH","DELETE","OPTIONS"));
    cors.setAllowedHeaders(List.of("Content-Type","Authorization","X-CSRF-Token","Idempotency-Key","Last-Event-ID"));
    cors.setAllowCredentials(true);
    var source=new UrlBasedCorsConfigurationSource();source.registerCorsConfiguration("/**",cors);
    http.cors(c->c.configurationSource(source))
      .csrf(c->c.csrfTokenRepository(new SessionCsrfTokenRepository())
          .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
          .requireCsrfProtectionMatcher(r->SessionFilter.path(r).startsWith("/api/v1/") && !List.of("GET","HEAD","OPTIONS").contains(r.getMethod())))
      .securityContext(c->c.securityContextRepository(new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()))
      // JWT每次请求重新校验；旧SESSION仅由现有登录服务维护，避免重复认证策略清除CSRF。
      .sessionManagement(c->c.disable())
      .requestCache(c->c.disable()).formLogin(c->c.disable()).httpBasic(c->c.disable()).logout(c->c.disable())
      .exceptionHandling(c->c.authenticationEntryPoint((r,w,e)->SecurityErrors.write(r,w,401,"UNAUTHENTICATED","请先登录"))
        .accessDeniedHandler((r,w,e)->SecurityErrors.write(r,w,403,e instanceof CsrfException?"CSRF_REJECTED":"FORBIDDEN",e instanceof CsrfException?"CSRF校验失败，请重新获取令牌":"当前角色没有此操作权限")))
      .authorizeHttpRequests(c->c
        // SSE 长连接结束时会再走一次 ASYNC/ERROR 派发；此时响应已提交，重新鉴权会触发
        // "Unable to handle the Spring Security Exception because the response is already committed"。
        // 首次派发已经校验过身份，这里放行异步与错误派发即可。
        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC,jakarta.servlet.DispatcherType.ERROR).permitAll()
        .requestMatchers(HttpMethod.OPTIONS,"/**").permitAll()
        .requestMatchers(SessionFilter.PUBLIC.toArray(String[]::new)).permitAll()
        // 健康探针匿名可达（只含状态，不含明细）；指标与健康明细仅管理员，避免队列深度与失败原因外泄。
        .requestMatchers("/actuator/health","/actuator/health/**").permitAll()
        .requestMatchers("/actuator/**").hasRole("ADMIN")
        .requestMatchers("/api/v1/auth/me","/api/v1/auth/logout","/api/v1/auth/workspace",
          "/api/v1/auth/email/change","/api/v1/auth/email/change-code","/api/v1/auth/password/change",
          "/api/v1/session/logout").authenticated()
        .requestMatchers("/api/v1/profile").hasRole("STUDENT")
        // 教师端展示指导学生掌握度：只放行这一条读接口，其余 analytics 读写仍限学生本人。
        .requestMatchers(HttpMethod.GET,"/api/v1/analytics/mastery-estimates")
          .hasAnyAuthority("student:analytics:read","teacher:analytics:read")
        // 教师端需要科目 ID 才能请求掌握度，知识树本身是对师生公开的教学资料，只放行这一条读接口。
        .requestMatchers(HttpMethod.GET,"/api/v1/public-courses/knowledge")
          .hasAnyRole("STUDENT","TEACHER")
        .requestMatchers("/api/v1/analytics/behavior-events",
          "/api/v1/analytics/behavior/**").hasAnyRole("STUDENT", "TEACHER", "ADMIN")
        .requestMatchers("/api/v1/messages/**").hasAnyRole("STUDENT", "TEACHER")
        // WebSocket 握手先过这里的鉴权，CONNECT 阶段再复核一次令牌并把 Principal 写进 STOMP 会话
        .requestMatchers(new org.springframework.security.web.util.matcher.AntPathRequestMatcher("/api/v1/ws"))
        .hasAnyRole("STUDENT", "TEACHER")
        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
        .requestMatchers("/api/v1/teacher/**").hasRole("TEACHER")
        .requestMatchers("/api/v1/teaching/**").hasRole("STUDENT")
        .requestMatchers(HttpMethod.GET,"/api/v1/analytics/**").hasAuthority("student:analytics:read")
        .requestMatchers(HttpMethod.HEAD,"/api/v1/analytics/**").hasAuthority("student:analytics:read")
        .requestMatchers("/api/v1/avatar/**","/api/v1/schools/**","/api/v1/public-courses/**",
          "/api/v1/professional-courses/**","/api/v1/qa/**","/api/v1/practice/**","/api/v1/plans/**",
          "/api/v1/mock-exams/**","/api/v1/interviews/**","/api/v1/analytics/study-events","/api/v1/news/**",
          "/api/v1/study-mode","/api/v1/study-supervision/**","/api/v1/jobs/**",
          "/api/v1/events","/api/v1/global-search","/api/v1/global-search/**","/api/v1/catalog/courses/**").access((authentication, context) ->
            new org.springframework.security.authorization.AuthorizationDecision(
                authentication.get().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_STUDENT"))
                && authentication.get().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("student:study:use"))))
        // 老师也要能上传任务附件：学生保持 student:study:use 约束，老师凭 TEACHER 角色即可。
        .requestMatchers("/api/v1/files/**").access((authentication, context) -> {
          var authorities = authentication.get().getAuthorities();
          boolean teacher = authorities.stream().anyMatch(a -> a.getAuthority().equals("ROLE_TEACHER"));
          boolean student = authorities.stream().anyMatch(a -> a.getAuthority().equals("ROLE_STUDENT"))
              && authorities.stream().anyMatch(a -> a.getAuthority().equals("student:study:use"));
          return new org.springframework.security.authorization.AuthorizationDecision(teacher || student);
        })
        .requestMatchers("/api/v1/**").denyAll()
        .anyRequest().permitAll())
      .addFilterBefore(new SessionFilter(jwt,permissions),CsrfFilter.class);
    return http.build();
  }
}
