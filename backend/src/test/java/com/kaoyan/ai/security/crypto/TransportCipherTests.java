/**
 * 文件说明：传输加密组件的单元测试，覆盖令牌结构、密钥派生、AAD 绑定与过期拒绝。
 */
package com.kaoyan.ai.security.crypto;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** 验证握手令牌只承载随机盐与过期时间，密钥由主密钥加令牌派生且不能跨令牌复用。 */
class TransportCipherTests {

  private TransportCipher cipher() { // 构造固定材料、固定有效期的传输加密组件。
    var properties = new CryptoProperties();
    properties.getTransport().setSecret("unit-test-transport-material");
    properties.getTransport().setTtlSeconds(600);
    return new TransportCipher(properties, "");
  }

  private String seal(String token, String plaintext) { // 用握手响应中的派生密钥加密请求体。
    byte[] key = Base64.getUrlDecoder().decode(cipher().handshakeKey(token));
    return AesGcm.sealText(key, plaintext, token);
  }

  @Test void tokenCarriesNoKeyAndDecryptsItsOwnCiphertext() { // 令牌本身不包含可读密钥，且能解开自己绑定的密文。
    var cipher = cipher();
    String token = cipher.issueToken();
    String key = cipher.handshakeKey(token);
    assertNotEquals(token, key);
    assertEquals(20, Base64.getUrlDecoder().decode(token).length);
    assertEquals(32, Base64.getUrlDecoder().decode(key).length);
    assertEquals("加密请求体", cipher.open(token, seal(token, "加密请求体")));
  }

  @Test void ciphertextBoundToAnotherTokenIsRejected() { // AAD 绑定令牌，换令牌无法解密，防止跨会话重放。
    var cipher = cipher();
    String first = cipher.issueToken();
    String second = cipher.issueToken();
    assertThrows(AesGcm.CipherFailureException.class, () -> cipher.open(second, seal(first, "只属于第一个令牌")));
  }

  @Test void expiredTokenIsRejectedBeforeDecryption() { // 过期令牌直接拒绝，不进入解密流程。
    var cipher = cipher();
    String expired = expiredToken();
    String key = cipher.handshakeKey(expired);
    String sealed = AesGcm.sealText(Base64.getUrlDecoder().decode(key), "过期内容", expired);
    var failure = assertThrows(AesGcm.CipherFailureException.class, () -> cipher.open(expired, sealed));
    assertTrue(failure.getMessage().contains("过期"));
  }

  @Test void malformedTokenIsRejected() { // 非法结构（长度或编码错误）统一按解密失败处理。
    var cipher = cipher();
    assertThrows(AesGcm.CipherFailureException.class, () -> cipher.open("not-base64!", "AAAA"));
    assertThrows(AesGcm.CipherFailureException.class,
        () -> cipher.open(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[8]), "AAAA"));
  }

  private static String expiredToken() { // 构造携带已过期时间戳的令牌字节。
    byte[] payload = new byte[20];
    System.arraycopy(AesGcm.randomBytes(16), 0, payload, 0, 16);
    long expiresAt = Instant.now().getEpochSecond() - 60;
    payload[16] = (byte) (expiresAt >>> 24);
    payload[17] = (byte) (expiresAt >>> 16);
    payload[18] = (byte) (expiresAt >>> 8);
    payload[19] = (byte) expiresAt;
    return Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
  }
}