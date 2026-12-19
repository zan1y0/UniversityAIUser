/**
 * 文件说明：Web MVC 扩展配置，注册自定义请求体解密参数解析器。
 */
package com.kaoyan.ai.config;

import com.kaoyan.ai.security.crypto.CryptoProperties;
import com.kaoyan.ai.security.crypto.TransportCipher;
import com.kaoyan.ai.web.crypto.DecryptBodyArgumentResolver;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC 扩展：只追加参数解析器，不覆盖 Spring Boot 默认的消息转换器与异常处理。
 */
@Configuration
public class WebMvcConfiguration implements WebMvcConfigurer {
  private final TransportCipher transport;
  private final CryptoProperties properties;

  /**
   * 构造 MVC 扩展。
   *
   * @param transport 传输加密组件
   * @param properties 加密配置
   */
  public WebMvcConfiguration(TransportCipher transport, CryptoProperties properties) {
    this.transport = transport;
    this.properties = properties;
  }

  @Override
  public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
    resolvers.add(new DecryptBodyArgumentResolver(transport, properties));
  }
}