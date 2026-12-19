/**
 * 文件说明：请求传输加密组件，签发一次性握手令牌并按令牌派生 AES-256-GCM 会话密钥。
 */
package com.kaoyan.ai.security.crypto;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 传输加密：握手接口下发短时效令牌，客户端用 HKDF 从令牌派生对称密钥加密请求体。
 * <p>令牌本身不含密钥，只含随机盐与过期时间；服务端由同一主密钥加令牌派生同一密钥，
 * 因此无需保存会话状态，也无法被重放到其它令牌的请求中（AAD 绑定令牌）。</p>
 */
@Component
public class TransportCipher {
  private static final Logger log = LoggerFactory.getLogger(TransportCipher.class);
  private static final int TOKEN_RANDOM_BYTES = 16;
  private static final int TOKEN_EXPIRY_BYTES = 4;
  private static final String INFO = "kaoyan-transport-v1:aes-256-gcm";

  private final byte[] masterKey;
  private final long ttlSeconds;

  /**
   * 构造传输加密组件。
   *
   * @param properties 加密配置
   * @param jwtSecret JWT 密钥，用作未显式配置传输密钥时的回退材料
   */
  public TransportCipher(CryptoProperties properties, @Value("${app.jwt.secret:}") String jwtSecret) {
    String material = properties.getTransport().getSecret();
    if (material == null || material.isBlank()) material = jwtSecret;
    if (material == null || material.isBlank()) {
      log.warn("未配置 APP_TRANSPORT_SECRET 且 JWT 密钥为空：传输密钥仅为进程内随机值，重启后旧令牌立即失效");
      material = AesGcm.randomHex(32);
    }
    this.masterKey = Hkdf.derive(Hkdf.material(material),
        "kaoyan-transport".getBytes(StandardCharsets.UTF_8), "transport-master", 32);
    this.ttlSeconds = Math.max(30, Math.min(3600, properties.getTransport().getTtlSeconds()));
  }

  /**
   * 签发新的握手令牌。
   *
   * @return 新令牌
   */
  public String issueToken() {
    long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
    byte[] payload = new byte[TOKEN_RANDOM_BYTES + TOKEN_EXPIRY_BYTES];
    System.arraycopy(AesGcm.randomBytes(TOKEN_RANDOM_BYTES), 0, payload, 0, TOKEN_RANDOM_BYTES);
    payload[TOKEN_RANDOM_BYTES] = (byte) (expiresAt >>> 24);
    payload[TOKEN_RANDOM_BYTES + 1] = (byte) (expiresAt >>> 16);
    payload[TOKEN_RANDOM_BYTES + 2] = (byte) (expiresAt >>> 8);
    payload[TOKEN_RANDOM_BYTES + 3] = (byte) expiresAt;
    return Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
  }

  /**
   * 读取令牌有效期秒数。
   *
   * @return 有效期秒数
   */
  public long ttlSeconds() {
    return ttlSeconds;
  }

  /**
   * 由令牌派生客户端使用的 AES-256 密钥。
   * <p>密钥不随令牌明文下发到不可信环境：握手响应同时返回派生密钥供浏览器加密，
   * 服务端在解密时用同一主密钥与令牌重新派生，从不信任客户端上报的密钥。</p>
   *
   * @param token 握手令牌
   * @return Base64URL（无填充）编码的 32 字节密钥
   */
  public String handshakeKey(String token) {
    byte[] key = keyBytes(decodeToken(token));
    try {
      return Base64.getUrlEncoder().withoutPadding().encodeToString(key);
    } finally {
      java.util.Arrays.fill(key, (byte) 0);
    }
  }

  /**
   * 用令牌解密请求体密文。
   *
   * @param token 握手令牌（同时作为 AAD 绑定到密文）
   * @param encoded Base64(IV || 密文 || 标签)
   * @return 明文字符串
   */
  public String open(String token, String encoded) {
    byte[] tokenBytes = decodeToken(token);
    long expiresAt = ((long) (tokenBytes[TOKEN_RANDOM_BYTES] & 0xff) << 24)
        | ((long) (tokenBytes[TOKEN_RANDOM_BYTES + 1] & 0xff) << 16)
        | ((long) (tokenBytes[TOKEN_RANDOM_BYTES + 2] & 0xff) << 8)
        | (long) (tokenBytes[TOKEN_RANDOM_BYTES + 3] & 0xff);
    if (Instant.now().getEpochSecond() > expiresAt) {
      throw new AesGcm.CipherFailureException("传输令牌已过期，请重新握手");
    }
    byte[] key = keyBytes(tokenBytes);
    try {
      return AesGcm.openText(key, encoded, token);
    } finally {
      java.util.Arrays.fill(key, (byte) 0);
    }
  }

  /**
   * 由主密钥与令牌盐派生 32 字节会话密钥。
   *
   * @param tokenBytes 令牌原始字节
   * @return 会话密钥
   */
  private byte[] keyBytes(byte[] tokenBytes) {
    return Hkdf.derive(masterKey, tokenBytes, INFO, 32);
  }

  /**
   * 解析并校验令牌结构。
   *
   * @param token Base64URL 令牌
   * @return 令牌原始字节
   */
  private static byte[] decodeToken(String token) {
    try {
      byte[] decoded = Base64.getUrlDecoder().decode(token);
      if (decoded.length != TOKEN_RANDOM_BYTES + TOKEN_EXPIRY_BYTES) {
        throw new AesGcm.CipherFailureException("传输令牌格式不合法");
      }
      return decoded;
    } catch (IllegalArgumentException e) {
      throw new AesGcm.CipherFailureException("传输令牌格式不合法");
    }
  }
}