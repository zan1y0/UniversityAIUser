/**
 * 文件说明：安全加密相关配置，声明数据库字段密钥、传输会话密钥、配置主密钥与出站地址策略。
 */
package com.kaoyan.ai.security.crypto;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 加密配置绑定：所有密钥优先从环境变量读取，配置文件只写占位符，任何密钥都不进入仓库。
 */
@Component
@ConfigurationProperties(prefix = "app.security.crypto")
public class CryptoProperties {
  private final Database database = new Database();
  private final Transport transport = new Transport();
  private final Config config = new Config();
  private final Outbound outbound = new Outbound();

  /**
   * 读取数据库敏感字段加密配置。
   *
   * @return 数据库字段加密配置
   */
  public Database getDatabase() {
    return database;
  }

  /**
   * 读取传输加密配置。
   *
   * @return 传输加密配置
   */
  public Transport getTransport() {
    return transport;
  }

  /**
   * 读取配置文件加密配置。
   *
   * @return 配置文件加密配置
   */
  public Config getConfig() {
    return config;
  }

  /**
   * 读取出站地址安全策略。
   *
   * @return 出站地址安全策略
   */
  public Outbound getOutbound() {
    return outbound;
  }

  /** 数据库敏感字段加密配置。 */
  public static class Database {
    /** Base64 或口令形式的字段加密主密钥，空表示使用开发/测试回退密钥。 */
    private String key = "";
    /** 是否在查询结果为空或解密失败时抛出异常；生产默认关闭，读取历史明文行时按原值返回。 */
    private boolean strict = false;

    /**
     * 读取字段加密主密钥。
     *
     * @return 主密钥文本
     */
    public String getKey() {
      return key;
    }

    /**
     * 设置字段加密主密钥。
     *
     * @param key 主密钥文本
     */
    public void setKey(String key) {
      this.key = key;
    }

    /**
     * 读取严格模式开关。
     *
     * @return 是否严格模式
     */
    public boolean isStrict() {
      return strict;
    }

    /**
     * 设置严格模式开关。
     *
     * @param strict 是否严格模式
     */
    public void setStrict(boolean strict) {
      this.strict = strict;
    }
  }

  /** 请求传输加密配置。 */
  public static class Transport {
    /** 握手令牌签发主密钥；为空时依次回退到 JWT 密钥和进程内随机密钥。 */
    private String secret = "";
    /** 握手令牌有效期秒数。 */
    private long ttlSeconds = 600;
    /** 是否强制所有敏感写接口必须加密；关闭时保持向后兼容的明文调用。 */
    private boolean required = false;

    /**
     * 读取传输主密钥。
     *
     * @return 主密钥文本
     */
    public String getSecret() {
      return secret;
    }

    /**
     * 设置传输主密钥。
     *
     * @param secret 主密钥文本
     */
    public void setSecret(String secret) {
      this.secret = secret;
    }

    /**
     * 读取令牌有效期。
     *
     * @return 有效期秒数
     */
    public long getTtlSeconds() {
      return ttlSeconds;
    }

    /**
     * 设置令牌有效期。
     *
     * @param ttlSeconds 有效期秒数
     */
    public void setTtlSeconds(long ttlSeconds) {
      this.ttlSeconds = ttlSeconds;
    }

    /**
     * 读取强制加密开关。
     *
     * @return 是否强制加密
     */
    public boolean isRequired() {
      return required;
    }

    /**
     * 设置强制加密开关。
     *
     * @param required 是否强制加密
     */
    public void setRequired(boolean required) {
      this.required = required;
    }
  }

  /** 配置文件加密配置。 */
  public static class Config {
    /** 配置主密钥；存在时启动阶段会把 ENC(...) 占位符解密为真实值。 */
    private String masterKey = "";

    /**
     * 读取配置主密钥。
     *
     * @return 主密钥文本
     */
    public String getMasterKey() {
      return masterKey;
    }

    /**
     * 设置配置主密钥。
     *
     * @param masterKey 主密钥文本
     */
    public void setMasterKey(String masterKey) {
      this.masterKey = masterKey;
    }
  }

  /** 出站地址安全策略，用于防 SSRF。 */
  public static class Outbound {
    /** 是否允许访问回环/内网地址；本地开发默认允许，生产应保持 false。 */
    private boolean allowPrivate = true;
    /** 即使 allowPrivate 为 false 也放行的主机白名单。 */
    private List<String> allowedHosts = new ArrayList<>();

    /**
     * 读取内网放行开关。
     *
     * @return 是否允许内网地址
     */
    public boolean isAllowPrivate() {
      return allowPrivate;
    }

    /**
     * 设置内网放行开关。
     *
     * @param allowPrivate 是否允许内网地址
     */
    public void setAllowPrivate(boolean allowPrivate) {
      this.allowPrivate = allowPrivate;
    }

    /**
     * 读取主机白名单。
     *
     * @return 主机白名单
     */
    public List<String> getAllowedHosts() {
      return allowedHosts;
    }

    /**
     * 设置主机白名单。
     *
     * @param allowedHosts 主机白名单
     */
    public void setAllowedHosts(List<String> allowedHosts) {
      this.allowedHosts = allowedHosts == null ? new ArrayList<>() : allowedHosts;
    }
  }
}