/**
 * 文件说明：AES-256-GCM 加解密封装，统一 IV 长度、认证标签位数与 Base64 载荷格式。
 */
package com.kaoyan.ai.security.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 认证加密工具：所有密钥长度固定 32 字节，IV 固定 12 字节，随机源为 JCE {@link SecureRandom}。
 * <p>密文格式为 {@code Base64(IV || CipherText || Tag)}；附加认证数据（AAD）用于把密文绑定到具体用途，
 * 例如传输加密绑定一次性令牌，避免不同用途的密文互相重放。</p>
 */
public final class AesGcm {
  private static final int KEY_BYTES = 32;
  private static final int IV_BYTES = 12;
  private static final int TAG_BITS = 128;
  private static final SecureRandom RANDOM = new SecureRandom();

  /**
   * 工具类不允许实例化。
   */
  private AesGcm() {}

  /**
   * 加密并返回 Base64 载荷。
   *
   * @param key 32 字节密钥
   * @param plaintext 明文字节
   * @param aad 附加认证数据，可为空数组但调用方必须固定传入
   * @return Base64(IV || 密文 || 标签)
   */
  public static String seal(byte[] key, byte[] plaintext, byte[] aad) {
    requireKey(key);
    try {
      byte[] iv = randomBytes(IV_BYTES);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
      if (aad != null && aad.length > 0) cipher.updateAAD(aad);
      byte[] sealed = cipher.doFinal(plaintext);
      byte[] payload = new byte[iv.length + sealed.length];
      System.arraycopy(iv, 0, payload, 0, iv.length);
      System.arraycopy(sealed, 0, payload, iv.length, sealed.length);
      return Base64.getEncoder().encodeToString(payload);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("AES-256-GCM 加密失败", e);
    }
  }

  /**
   * 解密 Base64 载荷，校验失败抛出 {@link CipherFailureException}，不泄漏底层细节。
   *
   * @param key 32 字节密钥
   * @param encoded Base64(IV || 密文 || 标签)
   * @param aad 与加密时一致的附加认证数据
   * @return 明文字节
   */
  public static byte[] open(byte[] key, String encoded, byte[] aad) {
    requireKey(key);
    byte[] payload;
    try {
      payload = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException e) {
      throw new CipherFailureException("密文不是合法的 Base64 载荷");
    }
    if (payload.length <= IV_BYTES + 16) throw new CipherFailureException("密文长度不合法");
    try {
      byte[] iv = new byte[IV_BYTES];
      System.arraycopy(payload, 0, iv, 0, IV_BYTES);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
      if (aad != null && aad.length > 0) cipher.updateAAD(aad);
      return cipher.doFinal(payload, IV_BYTES, payload.length - IV_BYTES);
    } catch (GeneralSecurityException e) {
      throw new CipherFailureException("密文认证失败或已损坏");
    }
  }

  /**
   * 加密 UTF-8 字符串。
   *
   * @param key 32 字节密钥
   * @param plaintext 明文
   * @param aad 附加认证数据
   * @return Base64 载荷
   */
  public static String sealText(byte[] key, String plaintext, String aad) {
    return seal(key, plaintext.getBytes(StandardCharsets.UTF_8),
        aad == null ? new byte[0] : aad.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 解密 UTF-8 字符串。
   *
   * @param key 32 字节密钥
   * @param encoded Base64 载荷
   * @param aad 附加认证数据
   * @return 明文
   */
  public static String openText(byte[] key, String encoded, String aad) {
    return new String(open(key, encoded, aad == null ? new byte[0] : aad.getBytes(StandardCharsets.UTF_8)),
        StandardCharsets.UTF_8);
  }

  /**
   * 生成密码学随机字节，供 IV、令牌和盐复用。
   *
   * @param length 字节数
   * @return 随机字节
   */
  public static byte[] randomBytes(int length) {
    byte[] out = new byte[length];
    RANDOM.nextBytes(out);
    return out;
  }

  /**
   * 生成十六进制随机串。
   *
   * @param byteLength 随机字节数
   * @return 小写十六进制字符串
   */
  public static String randomHex(int byteLength) {
    byte[] bytes = randomBytes(byteLength);
    StringBuilder sb = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) sb.append(String.format("%02x", b));
    return sb.toString();
  }

  private static void requireKey(byte[] key) {
    if (key == null || key.length != KEY_BYTES) {
      throw new IllegalStateException("AES-256 密钥必须是 32 字节");
    }
  }

  /**
   * 密文校验失败的受检语义异常，调用方统一转换为契约错误响应。
   */
  public static class CipherFailureException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * 构造失败异常。
     *
     * @param message 面向日志的错误说明
     */
    public CipherFailureException(String message) {
      super(message);
    }
  }
}