/**
 * 文件说明：安全相关接口，当前提供传输加密握手，用于下发一次性会话令牌。
 */
package com.kaoyan.ai.controller.security;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.security.crypto.TransportCipher;
import com.kaoyan.ai.web.crypto.DecryptBodyArgumentResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 安全接口：只负责握手，不返回任何用户数据，也不需要登录态。
 * <p>令牌短时效、不落地存储；客户端用令牌派生 AES-256-GCM 密钥加密后续敏感请求体。</p>
 */
@RestController
@RequestMapping("/api/v1/security")
public class SecurityController {
  private final TransportCipher transport;

  /**
   * 构造安全接口。
   *
   * @param transport 传输加密组件
   */
  public SecurityController(TransportCipher transport) {
    this.transport = transport;
  }

  /**
   * 下发传输加密握手令牌。
   *
   * @param request 当前 HTTP 请求，用于回填统一响应中的 traceId
   * @param response HTTP 响应，用于禁止缓存令牌
   * @return 统一响应信封，data 内为令牌、算法与有效期
   */
  @GetMapping("/handshake")
  public ObjectNode handshake(HttpServletRequest request, HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
    String token = transport.issueToken();
    ObjectNode data = Jsons.obj(
        "token", token,
        "key", transport.handshakeKey(token),
        "algorithm", DecryptBodyArgumentResolver.ALGORITHM,
        "ttlSeconds", transport.ttlSeconds());
    return Jsons.obj("code", "OK", "message", "操作成功", "data", data,
        "traceId", request.getAttribute("traceId"));
  }
}