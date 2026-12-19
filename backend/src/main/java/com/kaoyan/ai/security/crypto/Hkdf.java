/**
 * 文件说明：HKDF-SHA256 密钥派生工具（RFC 5869 extract + expand），用于从主密钥派生用途隔离的子密钥。
 */
package com.kaoyan.ai.security.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HKDF-SHA256 实现：同一主密钥通过不同 info 派生互不相同的子密钥，避免密钥复用。
 */
public final class Hkdf {
  private static final String MAC = "HmacSHA256";

  /**
   * 工具类不允许实例化。
   */
  private Hkdf() {}

  /**
   * 从主密钥派生指定长度的子密钥。
   *
   * @param ikm 主密钥材料
   * @param salt 盐值，可为空
   * @param info 用途标签，区分数据库字段、传输、配置等场景
   * @param length 输出字节数，不超过 255*32
   * @return 子密钥
   */
  public static byte[] derive(byte[] ikm, byte[] salt, String info, int length) {
    if (ikm == null || ikm.length == 0) throw new IllegalArgumentException("主密钥不能为空");
    if (length <= 0 || length > 255 * 32) throw new IllegalArgumentException("派生长度不合法");
    byte[] effectiveSalt = salt == null || salt.length == 0 ? new byte[32] : salt;
    byte[] prk = hmac(effectiveSalt, ikm);
    byte[] infoBytes = info == null ? new byte[0] : info.getBytes(StandardCharsets.UTF_8);
    byte[] out = new byte[length];
    byte[] block = new byte[0];
    int offset = 0;
    for (int counter = 1; offset < length; counter++) {
      byte[] input = new byte[block.length + infoBytes.length + 1];
      System.arraycopy(block, 0, input, 0, block.length);
      System.arraycopy(infoBytes, 0, input, block.length, infoBytes.length);
      input[input.length - 1] = (byte) counter;
      block = hmac(prk, input);
      int copy = Math.min(block.length, length - offset);
      System.arraycopy(block, 0, out, offset, copy);
      offset += copy;
    }
    Arrays.fill(prk, (byte) 0);
    return out;
  }

  /**
   * 计算 HMAC-SHA256。
   *
   * @param key 密钥
   * @param data 数据
   * @return 32 字节摘要
   */
  public static byte[] hmac(byte[] key, byte[] data) {
    try {
      Mac mac = Mac.getInstance(MAC);
      mac.init(new SecretKeySpec(key, MAC));
      return mac.doFinal(data);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 计算失败", e);
    }
  }

  /**
   * 把文本密钥材料转换为字节；Base64 32 字节优先，其它按 UTF-8 口令处理。
   *
   * @param material 配置中的密钥文本
   * @return 密钥材料字节
   */
  public static byte[] material(String material) {
    if (material == null || material.isBlank()) return new byte[0];
    String trimmed = material.trim();
    try {
      byte[] decoded = java.util.Base64.getDecoder().decode(trimmed);
      if (decoded.length >= 16) return decoded;
    } catch (IllegalArgumentException ignored) {
      // 不是 Base64，按口令处理。
    }
    return trimmed.getBytes(StandardCharsets.UTF_8);
  }
}