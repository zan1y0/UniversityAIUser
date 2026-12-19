/**
 * 文件说明：队列深度采样监视器，定时读取业务队列与死信队列的消息数，写入 Micrometer 指标、生成堆积告警，并通过健康检查暴露。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 队列深度与死信量监视器：把“堆积治理”从人工盯屏变成可采集、可告警的指标。
 *
 *堆积/死信告警
 * <p>此前 {@code app.mq.enabled=true} 时队列堆积只能靠人看管理后台，文档也提醒“高峰期要盯队列堆积与死信量”。
 * 本类按 {@code app.mq.monitor-interval-millis} 用 {@code queueDeclarePassive} 读取任务队列与死信队列的消息数：
 * 数值写入 Micrometer（{@code mq.queue.depth{queue=...}}，供 Prometheus 采集），超过 {@code alert-depth} /
 * {@code alert-dlq-depth} 时按阈值变化记录告警日志，同时把最近一次采样结果挂到 {@code /actuator/health}
 * 的 {@code mqQueues} 明细里，便于容器探针与人工排查共用一处数据。</p>
 *
 * <p>被动声明只读不改拓扑；每次采样单独建连接并在读完立即关闭，broker 断开时只记录一次失败并沿用上次数值，
 * 不会因为健康检查被高频调用而反复建连。死信不做自动重投，出现死信即需人工处理。</p>
 *
 * 队列深度采样监视器，定时读取业务队列与死信队列的消息数，写入 Micrometer 指标、生成堆积告警，并通过健康检查暴露。
 * <p>主要协作依赖：{@code ConnectionFactory connectionFactory}。</p>
 */
@Component("mqQueues")
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class MqQueueMonitor implements HealthIndicator {

  private static final Logger log = LoggerFactory.getLogger(MqQueueMonitor.class);
  /** 未采样时的占位值，避免指标把“还不知道”显示成 0。 */
  private static final long UNKNOWN = -1L;

  private final ConnectionFactory connectionFactory;
  private final MqProperties props;
  private final ObjectProvider<MqPublishMonitor> publishMonitor;
  private final Map<String, AtomicLong> depths = new ConcurrentHashMap<>();
  private final Map<String, Long> sampled = new ConcurrentHashMap<>();
  private volatile Instant sampledAt;
  private volatile boolean lastSampleFailed;
  /** 上次告警的阈值状态，只在跨过阈值或恢复时再记日志，避免每轮采样刷屏。 */
  private volatile boolean stackingAlerted;
  private volatile boolean deadLetterAlerted;

  /**
   * 创建监视器并为两个队列注册深度指标。
   *
   * @param connectionFactory RabbitMQ 连接工厂，用于被动读取队列消息数
   * @param props 消息队列配置，提供队列名与告警阈值
   * @param registry Micrometer 指标注册表
   * @param publishMonitor 发布确认监视器，健康检查中一并展示最近一次发布失败
   */
  // 步骤 1：保存连接工厂和配置，并给任务队列、死信队列各注册一个深度指标（初始 -1，表示还没采到数）。
  public MqQueueMonitor(ConnectionFactory connectionFactory, MqProperties props, MeterRegistry registry,
      ObjectProvider<MqPublishMonitor> publishMonitor) { // 初始化MqQueueMonitor，为任务队列与死信队列注册深度指标。
    this.connectionFactory = connectionFactory;
    this.props = props;
    this.publishMonitor = publishMonitor;
    gauge(registry, props.getJobQueue());
    gauge(registry, props.getDeadLetterQueue());
  }

  /**
   * 注册单个队列的深度指标，数值由采样线程更新。
   *
   * @param registry Micrometer 指标注册表
   * @param queue 队列名
   */
  // 步骤 2：注册一个队列深度指标：Gauge 读的是 AtomicLong 的当前值，采样线程更新它，指标那边就能看到最新数。
  private void gauge(MeterRegistry registry, String queue) { // 为指定队列注册深度指标。
    AtomicLong depth = depths.computeIfAbsent(queue, name -> new AtomicLong(UNKNOWN));
    Gauge.builder("mq.queue.depth", depth, AtomicLong::doubleValue)
        .description("队列中待消费的消息数，-1 表示尚未采样成功")
        .tags(Tags.of("queue", queue))
        .register(registry);
  }

  /**
   * 按配置间隔采样队列深度；启动后先等一个间隔，避开与拓扑声明、消费者启动争用连接。
   */
  // 步骤 3：定时触发采样；首次延迟也设成一个间隔，避开启动时和拓扑声明、消费者抢连接。
  @Scheduled(fixedDelayString = "${app.mq.monitor-interval-millis:30000}",
      initialDelayString = "${app.mq.monitor-interval-millis:30000}")
  public void scheduledSample() { // 按配置间隔采样队列深度。
    sampleQueues();
  }

  /**
   * 立即采样一次任务队列与死信队列的消息数，并更新指标、健康明细与告警。
   *
   * @return 队列名到消息数的映射；采样失败时返回上一次结果
   */
  // 步骤 4：立即采样一次两个队列的消息数，结果同时给指标、健康检查和告警用。
  public Map<String, Long> sampleQueues() { // 立即采样一次任务队列与死信队列的消息数。
    if (!props.isEnabled()) return Map.copyOf(sampled);
    Map<String, Long> counts = new LinkedHashMap<>();
    // 步骤 5：临时建一条连接和一个信道，用 queueDeclarePassive 只读地查消息数。
    // 为什么用 passive：它只问“这个队列现在有多少条”，不会新建或改动队列；队列不存在会直接报错。
    try (Connection connection = connectionFactory.createConnection(); Channel channel = connection.createChannel(false)) {
      counts.put(props.getJobQueue(), (long) channel.queueDeclarePassive(props.getJobQueue()).getMessageCount());
      counts.put(props.getDeadLetterQueue(),
          (long) channel.queueDeclarePassive(props.getDeadLetterQueue()).getMessageCount());
      lastSampleFailed = false;
    } catch (Exception e) {
      // 步骤 6：读失败时保留旧值、记下失败标记，等下一轮再试。
      lastSampleFailed = true;
      // 采样失败通常就是 broker 暂不可用，消费者恢复后下一轮会自愈，这里不重试、不抛出。
      log.debug("队列深度采样失败，沿用上次数值：{}", e.getMessage());
      return Map.copyOf(sampled);
    }
    // 步骤 7：这一轮结果写进两个地方：sampled 给健康检查看，depths 给 Micrometer 指标看。
    counts.forEach((queue, count) -> {
      sampled.put(queue, count);
      depths.computeIfAbsent(queue, name -> new AtomicLong(UNKNOWN)).set(count);
    });
    sampledAt = Instant.now();
    alert(counts);
    return counts;
  }

  /**
   * 跨过阈值或从告警中恢复时记录告警日志；死信优先于堆积，便于第一时间发现被拒绝的消息。
   *
   * @param counts 本次采样结果
   */
  // 步骤 8：只在“刚跨过阈值”或“刚恢复”时记日志，而不是每轮采样都刷一遍。
  //定时采集队列深度，超过阈值就告警
  private void alert(Map<String, Long> counts) { // 跨过阈值或从告警中恢复时记录告警日志。
    long deadLetters = counts.getOrDefault(props.getDeadLetterQueue(), 0L);
    long jobs = counts.getOrDefault(props.getJobQueue(), 0L);
    // 步骤 9：死信优先判断：死信出现说明有消息被拒绝或重试耗尽，比单纯堆积更需要马上处理。
    boolean deadLetterNow = deadLetters > props.getAlertDlqDepth();
    if (deadLetterNow != deadLetterAlerted) {
      deadLetterAlerted = deadLetterNow;
      if (deadLetterNow)
        log.warn("死信队列 {} 出现 {} 条消息（阈值 {}）：消费重试已耗尽或消息被拒绝，需人工核对后重放入队",
            props.getDeadLetterQueue(), deadLetters, props.getAlertDlqDepth());
      else log.info("死信队列 {} 已清空，告警解除", props.getDeadLetterQueue());
    }
    // 步骤 10：任务队列堆积超过阈值，说明消费速度跟不上入队速度。
    boolean stackingNow = jobs >= props.getAlertDepth();
    if (stackingNow != stackingAlerted) {
      stackingAlerted = stackingNow;
      if (stackingNow)
        log.warn("任务队列 {} 堆积 {} 条（阈值 {}）：消费者处理速度跟不上入队速度，需扩容实例或排查慢任务",
            props.getJobQueue(), jobs, props.getAlertDepth());
      else log.info("任务队列 {} 堆积已回落到 {} 条，告警解除", props.getJobQueue(), jobs);
    }
  }

  /**
   * 健康检查：展示最近一次采样结果、阈值与最近一次发布失败；未采样成功时不判定为故障，避免 broker 抖动引发重启。
   *
   * @return 健康状态，明细中带队列深度与发布确认信息
   */
  // 步骤 11：健康检查。还没采过样就先采一次；采样失败也不判故障，只把 lastSampleFailed 暴露出来，避免 broker 抖一下就让容器重启。
  @Override
  public Health health() { // 展示最近一次队列采样结果与发布确认状态。
    Map<String, Long> counts = sampled.isEmpty() ? sampleQueues() : Map.copyOf(sampled);
    Health.Builder builder = Health.up()
        .withDetail("queues", counts)
        .withDetail("jobQueueAlertDepth", props.getAlertDepth())
        .withDetail("deadLetterAlertDepth", props.getAlertDlqDepth())
        .withDetail("lastSampleFailed", lastSampleFailed);
    if (sampledAt == null) builder = builder.withDetail("sampledAt", "尚未采样");
    else builder = builder.withDetail("sampledAt", sampledAt.toString());
    MqPublishMonitor monitor = publishMonitor.getIfAvailable();
    if (monitor != null) {
      builder = builder.withDetail("lastPublishFailure", monitor.lastFailure() == null ? "无" : monitor.lastFailure());
      if (monitor.lastFailureAt() != null) builder = builder.withDetail("lastPublishFailureAt", monitor.lastFailureAt().toString());
    }
    return builder.build();
  }
}