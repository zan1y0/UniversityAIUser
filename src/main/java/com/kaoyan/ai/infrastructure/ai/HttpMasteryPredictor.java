/**
 * 文件说明：外部掌握度模型 HTTP 客户端，管理模型配置、请求及响应校验，并将不可用结果交给上层降级。
 */
package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Locale;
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
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * 外部掌握度模型 HTTP 客户端，管理模型配置、请求及响应校验，并将不可用结果交给上层降级。
 * <p>主要协作依赖：{@code JdbcTemplate jdbc}；{@code RestClient client}。</p>
 */
@Component
public class HttpMasteryPredictor implements MasteryPredictor, ApplicationRunner {
  /** 降级原因：模型未启用。 */
  public static final String REASON_DISABLED = "model_disabled";
  /** 降级原因：模型版本与配置不一致。 */
  public static final String REASON_VERSION_MISMATCH = "model_version_mismatch";
  /** 降级原因：调用超时。 */
  public static final String REASON_TIMEOUT = "model_timeout";
  /** 降级原因：响应结构或 JSON 不合法。 */
  public static final String REASON_INVALID = "model_response_invalid";
  /** 降级原因：服务返回错误状态码。 */
  public static final String REASON_HTTP_ERROR = "model_http_error";
  /** 降级原因：连接失败或地址无效等其它不可用情形。 */
  public static final String REASON_UNAVAILABLE = "model_unavailable_or_invalid";
  private static final Logger LOG = LoggerFactory.getLogger(HttpMasteryPredictor.class);
  private static final ObjectMapper JSON = new ObjectMapper();
  private final JdbcTemplate jdbc;
  private final RestClient client;
  private final String version;
  private final String previousVersion;
  private final boolean enabled;
  /** 上一次预测失败原因，按线程记录，仅用于上层日志区分降级来源。 */
  private final ThreadLocal<String> fallbackReason = new ThreadLocal<>();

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
      @Value("${ai.kt.model-version:kt-dkt-noid-v1}") String version,
      @Value("${ai.kt.previous-model-version:}") String previousVersion) {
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
      RestClient client) {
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
  private static RestClient connect(String baseUrl, int timeout) {
    try {
      URI url = URI.create(baseUrl);
      if (url.getHost() != null && ("http".equals(url.getScheme()) || "https".equals(url.getScheme()))) {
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
   * <p>失败时把原因写入线程内的降级原因，调用方可用 {@link #lastFallbackReason()} 区分「未启用 / 版本不匹配 / 超时 / 响应不合法 / 服务异常」。</p>
   *
   * @param input 预测或择校规则的完整输入
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  @Override
  public Optional<JsonNode> predict(JsonNode input) {
    fallbackReason.remove();
    if (client == null) {
      fallbackReason.set(enabled ? REASON_UNAVAILABLE : REASON_DISABLED);
      return Optional.empty();
    }
    try {
      String raw = client.post().uri("/v1/mastery").contentType(MediaType.APPLICATION_JSON)
          .body(input).retrieve().body(String.class);
      if (raw == null || raw.isBlank()) {
        fallbackReason.set(REASON_INVALID);
        return Optional.empty();
      }
      JsonNode output = JSON.readTree(raw);
      if (output == null || !output.isObject()) {
        fallbackReason.set(REASON_INVALID);
        return Optional.empty();
      }
      String actual = output.path("modelVersion").asText();
      if (!version.equals(actual)) {
        // 版本不匹配是最常见的静默降级来源：WARN 里同时给出期望值与实际值，便于直接定位配置错位。
        LOG.warn("知识追踪模型版本不匹配，按规则降级 expected={} actual={}", version, actual);
        fallbackReason.set(REASON_VERSION_MISMATCH);
        return Optional.empty();
      }
      if (output.path("knowledgeMastery").isArray() && output.path("recommendedQuestions").isArray())
        return Optional.of(output);
      LOG.warn("模型服务响应缺少 knowledgeMastery / recommendedQuestions 数组，按不可用处理");
      fallbackReason.set(REASON_INVALID);
    } catch (RestClientResponseException e) {
      fallbackReason.set(REASON_HTTP_ERROR);
      if (e.getStatusCode().is4xxClientError())
        LOG.warn("知识追踪请求被拒绝，请核对接口契约 modelVersion={} status={}", version, e.getStatusCode().value());
      else LOG.debug("知识追踪服务异常 modelVersion={} status={}", version, e.getStatusCode().value());
    } catch (ResourceAccessException e) {
      boolean timeout = isTimeout(e);
      fallbackReason.set(timeout ? REASON_TIMEOUT : REASON_UNAVAILABLE);
      LOG.debug("知识追踪模型不可达 modelVersion={} reason={} error={}", version, fallbackReason.get(),
          e.getClass().getSimpleName());
    } catch (RestClientException e) {
      // 读超时可能被包装成「读取响应失败」的 RestClientException，异常链里仍能找到 SocketTimeoutException。
      fallbackReason.set(isTimeout(e) ? REASON_TIMEOUT : REASON_UNAVAILABLE);
      LOG.debug("知识追踪模型调用失败 modelVersion={} reason={} error={}", version,
          fallbackReason.get(), e.getClass().getSimpleName());
    } catch (Exception e) {
      // JSON 结构错误与读流异常都在这里收口，绝不让推理故障穿透到业务接口。
      fallbackReason.set(REASON_INVALID);
      LOG.debug("知识追踪模型响应不合法 modelVersion={} error={}", version, e.getClass().getSimpleName());
    }
    return Optional.empty();
  }

  /**
   * LinUCB 在线学习：把一次真实作答作为反馈回传给模型服务。
   *
   * <p>注意这是<b>近似反馈</b>——严格的做法只应回传"确实被推荐过"的知识点，
   * 否则会把学生自发的练习当作策略采样，引入选择偏差。此处选择全量回传，
   * 让 A 矩阵和 b 向量随真实数据增长，比完全不更新好；若后续接入推荐快照，
   * 可在此处加"是否被推荐"的判断。
   *
   * @return 模型服务确认收到并更新返回 true，异常或未启用返回 false
   */
  @Override
  public boolean feedback(String userId, String knowledgeId, double reward) {
    if (client == null || !enabled) return false;
    if (userId == null || userId.isBlank() || knowledgeId == null || knowledgeId.isBlank()) return false;
    try {
      JsonNode body = com.kaoyan.ai.common.Jsons.obj(
          "userId", userId,
          "knowledgeId", knowledgeId,
          "recommended", 1,
          "reward", Math.max(0.0, Math.min(1.0, reward)));
      JsonNode output = client.post().uri("/v1/bandit/feedback")
          .contentType(MediaType.APPLICATION_JSON).body(body)
          .retrieve().body(JsonNode.class);
      return output != null && output.path("ok").asBoolean(false);
    } catch (RuntimeException e) {
      LOG.debug("LinUCB 反馈回传失败 knowledgeId={} error={}", knowledgeId, e.getClass().getSimpleName());
      return false;
    }
  }

  /**
   * 返回当前线程上一次预测的降级原因，成功后为空。
   *
   * @return 降级原因常量之一；本次预测成功或尚未调用时为 null
   */
  @Override
  public String lastFallbackReason() {
    return fallbackReason.get();
  }

  /**
   * 判断异常链里是否出现超时，读超时在不同 JDK 和连接工厂下可能被包装了多层。
   *
   * @param error 调用过程中捕获的异常
   * @return 异常链中出现套接字超时或超时字样时为 true
   */
  private static boolean isTimeout(Throwable error) {
    for (Throwable current = error; current != null; current = current.getCause()) {
      if (current instanceof SocketTimeoutException) return true;
      String name = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
      String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
      if (name.contains("timeout") || message.contains("timed out") || message.contains("timeout"))
        return true;
    }
    return false;
  }

  /**
   * 返回配置的模型版本标识，供预测结果、缓存和审计引用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override
  public String version() {
    return version;
  }

  /**
   * 判断外部掌握度服务是否已配置并启用。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  @Override
  public boolean enabled() {
    return enabled;
  }

  /**
   * 应用启动后登记当前模型信息，为预测及审计提供模型版本记录。
   *
   * @param args 程序启动参数
   */
  @Override
  public void run(ApplicationArguments args) {
    if (!enabled) return;
    register(previousVersion);
    register(version);
  }

  /**
   * 将配置的知识追踪模型版本信息登记到持久化存储。
   *
   * @param algorithmVersion 模型或算法版本标识
   */
  private void register(String algorithmVersion) {
    if (algorithmVersion.isBlank()) return;
    try {
      jdbc.update("INSERT INTO kt_model_versions (algorithm_version) VALUES (?)", algorithmVersion);
    } catch (DuplicateKeyException ignored) {
      // 多实例同时启动时复用已有登记。
    }
  }
}
