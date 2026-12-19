/**
 * 文件说明：配置文件敏感值加解密，支持在 yml/环境变量中书写 ENC(...) 占位符并由主密钥还原。
 */
package com.kaoyan.ai.security.crypto;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 配置加密工具：占位符格式 {@code ENC(Base64URL(IV||密文||标签))}。
 * <p>主密钥只从 {@code APP_CONFIG_MASTER_KEY} 环境变量或同名 JVM 系统属性读取，不写入任何配置文件。
 * 这样仓库里可以直接提交加密后的密文，运维只在部署环境注入主密钥。</p>
 */
public final class ConfigCipher {
  /** 配置密文前缀。 */
  public static final String PREFIX = "ENC(";
  /** 主密钥环境变量名。 */
  public static final String KEY_ENV = "APP_CONFIG_MASTER_KEY";
  /** 主密钥 JVM 系统属性名。 */
  public static final String KEY_PROPERTY = "app.security.crypto.config.master-key";
  private static final String AAD = "kaoyan-config:v1";

  /**
   * 工具类不允许实例化。
   */
  private ConfigCipher() {}

  /**
   * 判断配置值是否为 ENC 占位符。
   *
   * @param value 配置值
   * @return 是否占位符
   */
  public static boolean looksEncrypted(String value) {
    return value != null && value.startsWith(PREFIX) && value.endsWith(")");
  }

  /**
   * 解密 ENC 占位符；非占位符原样返回。
   *
   * @param value 配置值
   * @return 明文配置值
   */
  public static String decrypt(String value) {
    if (!looksEncrypted(value)) return value;
    byte[] key = key(masterKeyMaterial());
    try {
      String payload = value.substring(PREFIX.length(), value.length() - 1);
      return AesGcm.openText(key, payload, AAD);
    } finally {
      java.util.Arrays.fill(key, (byte) 0);
    }
  }

  /**
   * 用给定主密钥加密配置值，供离线工具生成 ENC 占位符。
   *
   * @param plaintext 明文
   * @param masterKeyMaterial 主密钥材料
   * @return ENC 占位符
   */
  public static String encrypt(String plaintext, String masterKeyMaterial) {
    byte[] key = key(masterKeyMaterial);
    try {
      String payload = AesGcm.sealText(key, plaintext, AAD);
      String urlSafe = Base64.getUrlEncoder().withoutPadding()
          .encodeToString(Base64.getDecoder().decode(payload));
      return PREFIX + urlSafe + ")";
    } finally {
      java.util.Arrays.fill(key, (byte) 0);
    }
  }

  /**
   * 从环境变量或系统属性读取主密钥材料。
   *
   * @return 主密钥材料
   */
  public static String masterKeyMaterial() {
    String property = System.getProperty(KEY_PROPERTY);
    if (property != null && !property.isBlank()) return property;
    String env = System.getenv(KEY_ENV);
    if (env != null && !env.isBlank()) return env;
    throw new IllegalStateException(
        "配置文件包含 ENC(...) 密文，但未提供主密钥：请设置环境变量 " + KEY_ENV + " 或系统属性 " + KEY_PROPERTY);
  }

  private static byte[] key(String material) {
    if (material == null || material.isBlank()) {
      throw new IllegalStateException("配置主密钥不能为空");
    }
    return Hkdf.derive(Hkdf.material(material),
        "kaoyan-config".getBytes(StandardCharsets.UTF_8), "config-values", 32);
  }
}