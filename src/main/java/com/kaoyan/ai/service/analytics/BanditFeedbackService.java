/**
 * 文件说明：在线反馈闭环，作答提交后异步把 LinUCB 奖励回传模型服务，超时与失败都不影响主提交。
 */
package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.infrastructure.ai.RuleMasteryPredictor;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * 在线反馈闭环，作答提交后异步把 LinUCB 奖励回传模型服务，超时与失败都不影响主提交。
 * <p>调用方式：由练习提交链路调用 {@link #reportAsync}，方法本身只做入队，真正的 HTTP 调用在独立线程执行。</p>
 * <p>主要协作依赖：{@code TrainingSequenceService training}；{@code RuleMasteryPredictor rules}；{@code RestClient client}。</p>
 */
@Service
public class BanditFeedbackService {
  /** 模型训练时使用的期望增益系数，与模型服务 bandit.expected_gain 保持一致。 */
  static final double EXPECTED_GAIN = 0.03;
  /** artifacts/serving_artifacts.json 中的全局先验，用于完全没有历史时的近似奖励。 */
  static final double PRIOR = 0.5216;
  /** 答错时保留的近似奖励比例，避免负反馈把奖励压成 0 而失去区分度。 */
  static final double ERROR_FACTOR = 0.2;
  /** 幂等键上限，超过后只清空键表，不阻断后续反馈。 */
  private static final int MAX_REPORTED = 4096;
  /** 单个反馈最多投递两次：首次失败允许重试一次，不多打。 */
  private static final int MAX_ATTEMPTS = 2;
  private static final Logger LOG = LoggerFactory.getLogger(BanditFeedbackService.class);

  private final TrainingSequenceService training;
  private final RuleMasteryPredictor rules;
  private final RestClient client;
  private final boolean enabled;
  private final ExecutorService executor;
  private final Set<String> reported = Collections.newSetFromMap(new ConcurrentHashMap<>());

  /**
   * 按配置装配反馈旁路：模型未启用或反馈开关关闭时完全不建线程和连接。
   *
   * @param training 训练序列整理服务
   * @param rules 规则掌握度预测器，用于计算作答前后的掌握度增量
   * @param ktEnabled 知识追踪总开关
   * @param baseUrl 模型服务基础地址
   * @param feedbackEnabled 在线反馈开关
   * @param timeout 反馈调用超时毫秒数，必须远小于主接口超时
   */
  @Autowired
  public BanditFeedbackService(TrainingSequenceService training, RuleMasteryPredictor rules,
      @Value("${ai.kt.enabled:false}") boolean ktEnabled,
      @Value("${ai.kt.base-url:http://127.0.0.1:8000}") String baseUrl,
      @Value("${ai.kt.feedback-enabled:true}") boolean feedbackEnabled,
      @Value("${ai.kt.feedback-timeout-ms:200}") int timeout) {
    this(training, rules, ktEnabled && feedbackEnabled, connect(baseUrl, timeout));
  }

  /**
   * 直接注入客户端构造，供测试装配可控的 HTTP 替身。
   *
   * @param training 训练序列整理服务
   * @param rules 规则掌握度预测器
   * @param enabled 反馈是否可用
   * @param client 模型服务客户端；为 null 表示地址不可用
   */
  BanditFeedbackService(TrainingSequenceService training, RuleMasteryPredictor rules,
      boolean enabled, RestClient client) {
    this.training = training;
    this.rules = rules;
    this.enabled = enabled;
    this.client = client;
    ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(256), runnable -> {
          Thread thread = new Thread(runnable, "kt-bandit-feedback");
          thread.setDaemon(true);
          return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    this.executor = pool;
  }

  /**
   * 构建反馈专用客户端，连接与读取超时都取 feedback-timeout-ms，保证旁路不会拖慢主提交。
   *
   * @param baseUrl 模型服务基础地址
   * @param timeout 超时毫秒数
   * @return 模型服务客户端；地址无效时为 null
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
      // 地址错误按反馈不可用处理，主流程不受影响。
    }
    LOG.warn("在线反馈地址无效，本次不发送 bandit 反馈");
    return null;
  }

  /**
   * 把一次作答登记为待发送反馈，只做入队，不等待网络结果。
   * <p>幂等口径：同一用户、同一知识点、同一作答序号只发送一次。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param knowledgeId 本次作答命中的知识点
   * @param attemptId 本次作答记录 ID，用于从训练序列里定位新增行
   * @param seq 本次作答的先后序号
   * @param correct 本次作答是否正确
   */
  public void reportAsync(String user, String subject, String knowledgeId, String attemptId, int seq,
      boolean correct) {
    if (!enabled || client == null) return;
    if (blank(user) || blank(subject) || blank(knowledgeId) || blank(attemptId)) return;
    String key = user + '|' + knowledgeId + '|' + seq;
    if (!reported.add(key)) return;
    if (reported.size() > MAX_REPORTED) reported.clear();
    try {
      executor.execute(() -> send(user, subject, knowledgeId, attemptId, correct));
    } catch (RejectedExecutionException e) {
      reported.remove(key);
      LOG.warn("在线反馈队列已满，本次反馈丢弃 knowledgeId={}", knowledgeId);
    }
  }

  /**
   * 计算奖励并投递反馈，网络异常只记日志，不向调用线程抛回。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param knowledgeId 本次作答命中的知识点
   * @param attemptId 本次作答记录 ID
   * @param correct 本次作答是否正确
   */
  private void send(String user, String subject, String knowledgeId, String attemptId, boolean correct) {
    long start = System.nanoTime();
    double reward;
    Double before = null;
    Double after = null;
    try {
      List<ObjectNode> rows = training.sequence(user, subject, Instant.now());
      List<ObjectNode> previous = new ArrayList<>(rows.size());
      for (ObjectNode row : rows)
        if (!attemptId.equals(row.path("eventId").asText())) previous.add(row);
      before = mastery(previous, knowledgeId);
      after = mastery(rows, knowledgeId);
      reward = reward(before, after, correct);
    } catch (RuntimeException e) {
      // 证据读取失败时退回期望增益口径，反馈链路本身不能失败。
      reward = reward(null, null, correct);
      LOG.debug("在线反馈掌握度增量不可用，改用期望增益近似 knowledgeId={} error={}",
          knowledgeId, e.getClass().getSimpleName());
    }
    String body = obj("userId", user, "knowledgeId", knowledgeId, "recommended", 1,
        "reward", reward).toString();
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        client.post().uri("/v1/bandit/feedback").contentType(MediaType.APPLICATION_JSON).body(body)
            .retrieve().toBodilessEntity();
        LOG.info("knowledgeTracing feedback knowledgeId={} reward={} masteryBefore={} masteryAfter={} "
            + "latencyMs={} delivered=true attempt={}", knowledgeId, reward, before, after,
            (System.nanoTime() - start) / 1_000_000, attempt);
        return;
      } catch (RuntimeException e) {
        LOG.debug("在线反馈投递失败 knowledgeId={} attempt={} error={}", knowledgeId, attempt,
            e.getClass().getSimpleName());
      }
    }
    LOG.warn("knowledgeTracing feedback knowledgeId={} reward={} delivered=false latencyMs={}",
        knowledgeId, reward, (System.nanoTime() - start) / 1_000_000);
  }

  /**
   * 读取指定知识点在给定训练序列上的规则掌握度。
   *
   * @param rows 训练序列
   * @param knowledgeId 知识点标识
   * @return 规则掌握度；该知识点没有有效作答证据时为 null
   */
  private Double mastery(List<ObjectNode> rows, String knowledgeId) {
    RuleMasteryPredictor.Evidence evidence = rules.summarize(rows).get(knowledgeId);
    return evidence == null ? null : evidence.mastery();
  }

  /**
   * 计算回传奖励。
   * <p>主口径：本次作答带来的规则掌握度增量，按 {@link #EXPECTED_GAIN} 缩放到与训练时相同的奖励量级；
   * 拿不到增量（例如该知识点首次作答）时用期望增益 0.03·m(1−m) 近似，无任何证据时取模型先验。</p>
   *
   * @param before 作答前的规则掌握度，可为 null
   * @param after 作答后的规则掌握度，可为 null
   * @param correct 本次作答是否正确
   * @return 0 到 1 之间的奖励值
   */
  static double reward(Double before, Double after, boolean correct) {
    if (before != null && after != null) {
      double delta = after - before;
      if (delta > 0) return round(EXPECTED_GAIN * Math.min(1.0, delta));
      if (delta < 0) return 0.0;
    }
    double mastery = after != null ? after : before != null ? before : PRIOR;
    double gain = EXPECTED_GAIN * mastery * (1.0 - mastery);
    return round(correct ? gain : gain * ERROR_FACTOR);
  }

  /**
   * 保留六位小数，避免日志里出现一长串浮点尾数。
   *
   * @param value 待格式化的浮点数
   * @return 保留六位小数的数值
   */
  private static double round(double value) {
    return Math.round(value * 1_000_000d) / 1_000_000d;
  }

  /**
   * 判断字符串是否为空或只有空白。
   *
   * @param value 待检查的字符串
   * @return 为空或全空白时为 true
   */
  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  /**
   * 应用关闭时停止反馈线程，避免残留非守护任务影响停机。
   */
  @PreDestroy
  public void shutdown() {
    executor.shutdownNow();
  }
}
