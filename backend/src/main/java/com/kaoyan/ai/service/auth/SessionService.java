package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.*;

/**
 * SessionService 的业务服务契约，实现位于 impl 包。
 */
public interface SessionService {

  String csrf(HttpServletRequest r);

  String user(HttpServletRequest r);

  String role(HttpServletRequest r);

  ObjectNode login(HttpServletRequest r, String name, String password);

  void logout(HttpServletRequest r);
}
