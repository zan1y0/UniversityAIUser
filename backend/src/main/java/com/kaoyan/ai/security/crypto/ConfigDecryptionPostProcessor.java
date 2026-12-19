/**
 * 文件说明：配置解密环境后处理器，在 Spring 读取配置前把 ENC(...) 占位符替换为明文覆盖层。
 */
package com.kaoyan.ai.security.crypto;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

/**
 * 环境后处理器：扫描已加载的属性源，把 {@code ENC(...)} 值解密后放入最高优先级的覆盖层。
 * <p>不装饰原始属性源，避免 Spring 配置属性链在解析 {@code ENC(...)} 时递归回调自身；</p>
 * <p>必须排在 {@code ConfigDataEnvironmentPostProcessor} 之后，保证 application.yml 已加载完毕，
 * 注册位置为 {@code META-INF/spring.factories}。</p>
 */
public class ConfigDecryptionPostProcessor implements EnvironmentPostProcessor, Ordered {
  private static final String OVERLAY_NAME = "encrypted-config-overlay";

  @Override
  public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
    Map<String, Object> decrypted = new LinkedHashMap<>();
    for (PropertySource<?> source : environment.getPropertySources()) {
      if (!(source instanceof EnumerablePropertySource<?> enumerable)) continue;
      for (String name : enumerable.getPropertyNames()) {
        Object value = source.getProperty(name);
        if (value instanceof String text && ConfigCipher.looksEncrypted(text)) {
          decrypted.put(name, ConfigCipher.decrypt(text));
        }
      }
    }
    if (!decrypted.isEmpty()) {
      environment.getPropertySources().addFirst(new MapPropertySource(OVERLAY_NAME, decrypted));
    }
  }

  @Override
  public int getOrder() {
    // ConfigDataEnvironmentPostProcessor 的顺序是 HIGHEST_PRECEDENCE + 10，这里必须更靠后。
    return Ordered.HIGHEST_PRECEDENCE + 11;
  }
}