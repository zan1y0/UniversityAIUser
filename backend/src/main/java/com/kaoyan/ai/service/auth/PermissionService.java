package com.kaoyan.ai.service.auth;

import java.util.List;

/**
 * PermissionService 的业务服务契约，实现位于 impl 包。
 */
public interface PermissionService {

  List<String> roles(String user);

  List<String> permissions(String role);

  void requireRole(String user,String role);

  List<String> validate(String user, String role, Object version);
}
