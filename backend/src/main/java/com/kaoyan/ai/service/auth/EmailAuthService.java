package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.service.auth.AccountInputs.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import jakarta.servlet.http.*;

/**
 * EmailAuthService 的业务服务契约，实现位于 impl 包。
 */
public interface EmailAuthService {

  ObjectNode login(JsonNode body, HttpServletRequest request, HttpServletResponse response, boolean legacySession);

  ObjectNode register(JsonNode body, HttpServletRequest request, HttpServletResponse response);

  void insert(String id, String email, String name, String hash, String status, boolean verified, boolean terms);

  void createProfile(String id, String email, String name);

  ObjectNode switchRole(JsonNode body, HttpServletRequest request, HttpServletResponse response);

  ObjectNode current(HttpServletRequest request);

  EmailAccount authenticate(String mailbox, String password);

  void verifyPassword(EmailAccount account, String password);

  String hash(String password);

  boolean matchesLegacy(EmailAccount account, String password);

  boolean matchesStored(EmailAccount account, String password);
}
