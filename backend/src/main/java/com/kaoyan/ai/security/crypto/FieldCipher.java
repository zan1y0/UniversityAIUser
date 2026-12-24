/**
 * 文件说明：数据库敏感字段加解密组件，负责消息内容、好友申请留言与教学通知文本的落库加密和读取解密。
 */
package com.kaoyan.ai.security.crypto;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 字段级加密：密文格式 {@code v1:Base64(IV||密文||标签)}，带版本前缀便于后续平滑升级算法。
 * <p>历史明文行没有前缀，读取时按原值返回，因此不需要数据迁移即可上线；新写入与更新一律加密。</p>
 */
@Component
public class FieldCipher {
  private static final Logger log = LoggerFactory.getLogger(FieldCipher.class);
  /** 密文版本前缀，升级算法时新增 v2 前缀并保留 v1 解密分支。 */
  public static final String PREFIX = "v1:";
  private static final String AAD = "kaoyan-db-field:v1";
  private static final byte[] DEV_KEY = Hkdf.derive(
      "kaoyan-ai-local-development-field-key".getBytes(StandardCharsets.UTF_8),
      "kaoyan-db-field-dev".getBytes(StandardCharsets.UTF_8), "db-field", 32);

  private final CryptoProperties properties;
  private final Environment environment;
  private byte[] key;

  /**
   * 构造字段加密组件。
   *
   * @param properties 加密配置
   * @param environment 运行环境，用于判断是否生产 profile
   */
  public FieldCipher(CryptoProperties properties, Environment environment) {
    this.properties = properties;
    this.environment = environment;
  }

  /**
   * 初始化密钥：优先使用 {@code app.security.crypto.database.key} 或环境变量 {@code APP_CRYPTO_DB_KEY}。
   */
  @PostConstruct
  void init() {
    String material = firstNonBlank(properties.getDatabase().getKey(), System.getenv("APP_CRYPTO_DB_KEY"));
    if (material.isBlank()) {
      if (isProduction()) {
        log.error("未配置 APP_CRYPTO_DB_KEY：生产环境的数据库敏感字段加密不可用，写入消息将失败");
        key = null;
      } else {
        log.warn("未配置 APP_CRYPTO_DB_KEY，使用本地开发回退密钥；生产环境必须显式配置");
        key = DEV_KEY.clone();
      }
    } else {
      key = Hkdf.derive(Hkdf.material(material),
          "kaoyan-db-field".getBytes(StandardCharsets.UTF_8), "db-field", 32);
    }
    com.kaoyan.ai.infrastructure.mybatis.handler.EncryptedStringTypeHandler.install(this);
  }

  /**
   * 加密单个文本字段。
   *
   * @param plaintext 明文，允许为 null
   * @return 密文，null 原样返回
   */
  // 【答辩】数据库敏感字段加密：聊天内容/通知写入前调用这里，密文统一带 v1: 前缀。
  public String encrypt(String plaintext) {
    if (plaintext == null || plaintext.isEmpty()) return plaintext;
    requireKey();
    return PREFIX + AesGcm.sealText(key, plaintext, AAD);
  }

  /**
   * 解密单个文本字段；没有 v1 前缀的历史明文按原值返回。
   *
   * @param stored 数据库中的值
   * @return 明文
   */
  public String decrypt(String stored) {
    if (stored == null || !stored.startsWith(PREFIX)) return stored;
    requireKey();
    try {
      return AesGcm.openText(key, stored.substring(PREFIX.length()), AAD);
    } catch (AesGcm.CipherFailureException e) {
      if (properties.getDatabase().isStrict()) throw e;
      log.warn("字段密文解密失败，按占位文本返回：{}", e.getMessage());
      return "[无法解密的内容]";
    }
  }

  /**
   * 判断字符串是否为本组件产出的密文。
   *
   * @param value 待判断字符串
   * @return 是否密文
   */
  public static boolean isEncrypted(String value) {
    return value != null && value.startsWith(PREFIX);
  }

  private void requireKey() {
    if (key == null) throw new IllegalStateException("数据库字段加密密钥未配置：请设置 APP_CRYPTO_DB_KEY");
  }

  private boolean isProduction() {
    for (String profile : environment.getActiveProfiles()) {
      if ("prod".equalsIgnoreCase(profile)) return true;
    }
    return false;
  }

  private static String firstNonBlank(String... values) {
    for (String value : values) {
      if (value != null && !value.isBlank()) return value;
    }
    return "";
  }
}