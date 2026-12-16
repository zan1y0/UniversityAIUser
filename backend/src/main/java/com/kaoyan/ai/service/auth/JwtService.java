package com.kaoyan.ai.service.auth;

import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.security.oauth2.jwt.*;

/**
 * JwtService 的业务服务契约，实现位于 impl 包。
 */
public interface JwtService {

  public static final String COOKIE = "AUTH_TOKEN";

  public static final String REFRESH_COOKIE = "REFRESH_TOKEN";

  Optional<String> token(HttpServletRequest request);

  Jwt verify(String token);

  void issue(String user, HttpServletResponse response);

  void issue(String user, String role, HttpServletResponse response);

  void issue(String user, String role, long version, HttpServletResponse response);

  void touch(Jwt jwt);

  void refresh(HttpServletRequest request, HttpServletResponse response);

  void revoke(HttpServletRequest request, HttpServletResponse response);

  void clear(HttpServletResponse response);

  void revokeActive(HttpServletRequest request);
}
