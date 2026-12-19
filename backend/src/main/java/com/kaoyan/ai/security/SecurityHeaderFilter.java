package com.kaoyan.ai.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 补充两类容器/框架不会自动设置的响应头，消除本地 ZAP 扫描的剩余告警：
 * <p>1) Swagger UI 文档页没有 CSP（生产已关闭 springdoc，仅开发/本地暴露）；
 * <p>2) CORS 拒绝时 Spring 的 {@code CorsFilter} 写 {@code Invalid CORS request} 却不带 Content-Type。
 * 过滤器必须排在 Spring Security 之前，才能包住安全链里 CORS 过滤器写出的响应。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityHeaderFilter extends OncePerRequestFilter {

  /** 文档页只由 Spring MVC 提供，允许内联脚本/样式以满足 Swagger UI 的渲染方式。 */
  private static final String DOC_CSP = "default-src 'self'; base-uri 'self'; object-src 'none'; "
      + "frame-ancestors 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
      + "img-src 'self' data:; font-src 'self' data:; connect-src 'self'";

  private static final Set<String> DOC_PATHS = Set.of("/swagger-ui", "/v3/api-docs", "/contract/openapi.json");

  /** 非文档响应不加载任何资源，仅禁止被嵌入和嗅探，避免接口 JSON/文件下载被当作页面利用。 */
  private static final String API_CSP = "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'";

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    boolean doc = DOC_PATHS.stream().anyMatch(path::startsWith);
    // 基础安全响应头对所有响应生效；CSP 对文档页与接口页分别给出最小策略。
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("X-Frame-Options", "DENY");
    response.setHeader("Referrer-Policy", "no-referrer");
    response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    response.setHeader("Cross-Origin-Opener-Policy", "same-origin");
    response.setHeader("Cross-Origin-Resource-Policy", "same-site");
    if (doc) {
      response.setHeader("Content-Security-Policy", DOC_CSP);
    } else if (!response.containsHeader("Content-Security-Policy")) {
      response.setHeader("Content-Security-Policy", API_CSP);
    }
    // HSTS 只在真正通过 HTTPS 访问时下发，避免本地 HTTP 调试被浏览器长期强制 HTTPS。
    if (request.isSecure()) {
      response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
    }
    chain.doFilter(request, new ContentTypeFallback(response));
  }

  /** 输出体开始写入时若仍没有 Content-Type，按纯文本补一个，避免无类型响应被浏览器嗅探。 */
  static final class ContentTypeFallback extends HttpServletResponseWrapper {

    ContentTypeFallback(HttpServletResponse response) {
      super(response);
    }

    private void ensureContentType() {
      if (getContentType() == null) {
        setContentType("text/plain;charset=UTF-8");
      }
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
      ensureContentType();
      return super.getOutputStream();
    }

    @Override
    public PrintWriter getWriter() throws IOException {
      ensureContentType();
      return super.getWriter();
    }
  }
}