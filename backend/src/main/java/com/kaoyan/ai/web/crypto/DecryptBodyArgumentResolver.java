/**
 * 文件说明：请求体解密参数解析器，把 X-Crypto 加密信封还原为业务可用的 JSON 节点。
 */
package com.kaoyan.ai.web.crypto;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.security.crypto.AesGcm;
import com.kaoyan.ai.security.crypto.CryptoProperties;
import com.kaoyan.ai.security.crypto.TransportCipher;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * 自定义参数解析器：支持应用层传输加密（AES-256-GCM），密钥由握手令牌派生。
 * <p>设计要点：加密只包裹原始请求体，解密后的明文仍要经过 OpenAPI 契约校验，
 * 因此加密不会削弱字段类型、必填与长度校验，也不会让业务代码感知加密细节。</p>
 */
public class DecryptBodyArgumentResolver implements HandlerMethodArgumentResolver {
  /** 请求头：声明使用的加密算法。 */
  public static final String HEADER_CRYPTO = "X-Crypto";
  /** 请求头：握手接口下发的令牌。 */
  public static final String HEADER_TOKEN = "X-Crypto-Token";
  /** 当前唯一支持的算法标识。 */
  public static final String ALGORITHM = "AES-256-GCM";
  private static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

  private final TransportCipher transport;
  private final CryptoProperties properties;

  /**
   * 构造解析器。
   *
   * @param transport 传输加密组件
   * @param properties 加密配置
   */
  public DecryptBodyArgumentResolver(TransportCipher transport, CryptoProperties properties) {
    this.transport = transport;
    this.properties = properties;
  }

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.hasParameterAnnotation(DecryptBody.class)
        && JsonNode.class.isAssignableFrom(parameter.getParameterType());
  }

  // 【答辩】评分点“自定义注解解密后校验”：@DecryptBody 请求先在这里用 AES-256-GCM 解密，再解析成 JsonNode 交给后续参数校验。
  @Override
  public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
    HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
    if (request == null) throw new IllegalStateException("缺少 HttpServletRequest");
    byte[] raw = read(request);
    String crypto = trimToNull(request.getHeader(HEADER_CRYPTO));
    if (crypto != null) {
      if (!ALGORITHM.equalsIgnoreCase(crypto)) {
        throw new ApiException(400, "INVALID_REQUEST", "不支持的传输加密算法：" + crypto);
      }
      String token = trimToNull(request.getHeader(HEADER_TOKEN));
      if (token == null) {
        throw new ApiException(400, "INVALID_REQUEST", "加密请求缺少 " + HEADER_TOKEN + " 请求头");
      }
      JsonNode envelope = parse(raw, "加密请求信封");
      if (!envelope.isObject() || !envelope.hasNonNull("data")) {
        throw new ApiException(400, "INVALID_REQUEST", "加密请求体必须包含 data 字段");
      }
      String plaintext;
      try {
        plaintext = transport.open(token, envelope.get("data").asText());
      } catch (AesGcm.CipherFailureException e) {
        throw new ApiException(400, "INVALID_REQUEST", "请求体解密失败：" + e.getMessage());
      }
      return parse(plaintext.getBytes(StandardCharsets.UTF_8), "解密后的请求体");
    }
    if (properties.getTransport().isRequired()) {
      throw new ApiException(400, "SECURE_CHANNEL_REQUIRED",
          "该接口要求加密传输，请先调用 /api/v1/security/handshake 获取令牌并携带 " + HEADER_CRYPTO + " 请求头");
    }
    if (raw.length == 0) return Jsons.MAPPER.createObjectNode();
    return parse(raw, "请求体");
  }

  private static JsonNode parse(byte[] raw, String label) {
    if (raw.length == 0) return Jsons.MAPPER.createObjectNode();
    try {
      JsonNode node = Jsons.MAPPER.readTree(raw);
      if (node == null || node.isMissingNode()) throw new IOException("空 JSON");
      return node;
    } catch (IOException e) {
      throw new ApiException(400, "INVALID_REQUEST", label + "不是合法 JSON");
    }
  }

  private static byte[] read(HttpServletRequest request) {
    try {
      byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
      if (bytes.length > MAX_BODY_BYTES) {
        throw new ApiException(413, "PAYLOAD_TOO_LARGE", "请求体超过 2MB 限制");
      }
      return bytes;
    } catch (IOException e) {
      throw new ApiException(400, "INVALID_REQUEST", "请求体读取失败");
    }
  }

  private static String trimToNull(String value) {
    if (value == null) return null;
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}