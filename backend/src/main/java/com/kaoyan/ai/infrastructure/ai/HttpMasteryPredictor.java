/**
 * 文件说明：外部掌握度模型 HTTP 客户端，管理模型配置、请求及响应校验，并将不可用结果交给上层降级。
 */
package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 外部掌握度模型 HTTP 客户端，管理模型配置、请求及响应校验，并将不可用结果交给上层降级。
 * <p>主要协作依赖：{@code JdbcTemplate jdbc}；{@code RestClient client}。</p>
 */
@Component
public class HttpMasteryPredictor implements MasteryPredictor, ApplicationRunner {
  private static final Logger LOG = LoggerFactory.getLogger(HttpMasteryPredictor.class);
  private final JdbcTemplate jdbc;
  private final RestClient client;
  private final String version;
  private final String previousVersion;
  private final boolean enabled;

  /**
   * 创建HttpMasteryPredictor实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param jdbc Spring JDBC 数据库访问组件
   * @param enabled 功能开关
   * @param baseUrl 外部服务基础地址
   * @param timeout 调用或等待允许的时间上限
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param previousVersion 写入前的资源版本
   */
  @Autowired
  public HttpMasteryPredictor(JdbcTemplate jdbc,
      @Value("${ai.kt.enabled:false}") boolean enabled,
      @Value("${ai.kt.base-url:}") String baseUrl,
      @Value("${ai.kt.timeout-ms:800}") int timeout,
      @Value("${ai.kt.model-version:kt-gkt-v1}") String version,
      @Value("${ai.kt.previous-model-version:}") String previousVersion) { // 初始化HttpMasteryPredictor，保存依赖或初始数据。
    this(jdbc, enabled, version, previousVersion, enabled ? connect(baseUrl, timeout) : null);
  }

  /**
   * 创建HttpMasteryPredictor实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param jdbc Spring JDBC 数据库访问组件
   * @param enabled 功能开关
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param previousVersion 写入前的资源版本
   * @param client 客户端生成的消息幂等标识
   */
  HttpMasteryPredictor(JdbcTemplate jdbc, boolean enabled, String version, String previousVersion,
      RestClient client) { // 初始化HttpMasteryPredictor，保存依赖或初始数据。
    this.jdbc = jdbc;
    this.version = version;
    this.previousVersion = previousVersion;
    this.enabled = enabled;
    this.client = client;
  }

  /**
   * 按连接配置构建 HTTP 客户端，为外部模型调用设置连接相关约束。
   *
   * @param baseUrl 外部服务基础地址
   * @param timeout 调用或等待允许的时间上限
   * @return 处理得到的 {@code RestClient} 对象，供调用链后续步骤使用
   */
  private static RestClient connect(String baseUrl, int timeout) { // 按连接配置构建 HTTP 客户端，为外部模型调用设置连接相关约束。
    try {
      URI url = URI.create(baseUrl);
      if (url.getHost() != null && ("http".equals(url.getScheme()) || "https".equals(url.getScheme()))) {
        com.kaoyan.ai.infrastructure.outbound.OutboundUrlGuard.verify(url);
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.max(1, timeout));
        factory.setReadTimeout(Math.max(1, timeout));
        return RestClient.builder().requestFactory(factory).baseUrl(baseUrl).build();
      }
    } catch (IllegalArgumentException ignored) {
      // 配置错误按外部服务不可用处理。
    }
    LOG.warn("知识追踪模型地址无效，启用本地降级");
    return null;
  }

  /**
   * 按模型协议提交掌握度输入，检查响应结构和版本，异常或不合格结果按不可用返回供上层降级。
   *
   * @param input 预测或择校规则的完整输入
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  @Override
  public Optional<JsonNode> predict(JsonNode input) { // 按模型协议提交掌握度输入，检查响应结构和版本，异常或不合格结果按不可用返回供上层降级。
    if (client == null) return Optional.empty();
    try {
      JsonNode output = client.post().uri("/v1/mastery").contentType(MediaType.APPLICATION_JSON)
          .body(input).retrieve().body(JsonNode.class);
      if (output != null && output.isObject() && version.equals(output.path("modelVersion").asText())
          && output.path("knowledgeMastery").isArray()
          && output.path("recommendedQuestions").isArray()) return Optional.of(output);
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().is4xxClientError())
        LOG.warn("知识追踪请求被拒绝，请核对接口契约 modelVersion={} status={}", version, e.getStatusCode().value());
      else LOG.warn("知识追踪服务异常，本次降级为规则口径 modelVersion={} status={}", version, e.getStatusCode().value());
    } catch (RuntimeException e) {// 模型降级 WARN 日志
      LOG.warn("知识追踪模型调用失败，本次降级为规则口径 modelVersion={} error={} 原因={}",
          version, e.getClass().getSimpleName(), e.getMessage());
    }
    return Optional.empty();
  }

  /**
   * 返回配置的模型版本标识，供预测结果、缓存和审计引用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override
  public String version() { // 返回配置的模型版本标识，供预测结果、缓存和审计引用。
    return version;
  }

  /**
   * 判断外部掌握度服务是否已配置并启用。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  @Override
  public boolean enabled() { // 判断外部掌握度服务是否已配置并启用。
    return enabled;
  }

  /**
   * 应用启动后登记当前模型信息，为预测及审计提供模型版本记录。
   *
   * @param args 程序启动参数
   */
  @Override
  public void run(ApplicationArguments args) { // 应用启动后登记当前模型信息，为预测及审计提供模型版本记录。
    if (!enabled) return;
    register(previousVersion);
    register(version);
  }

  /**
   * 将配置的知识追踪模型版本信息登记到持久化存储。
   *
   * @param algorithmVersion 模型或算法版本标识
   */
  private void register(String algorithmVersion) { // 将配置的知识追踪模型版本信息登记到持久化存储。
    if (algorithmVersion.isBlank()) return;
    try {
      jdbc.update("INSERT INTO kt_model_versions (algorithm_version) VALUES (?)", algorithmVersion);
    } catch (DuplicateKeyException ignored) {
      // 多实例同时启动时复用已有登记。
    }
  }
}
