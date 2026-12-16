/**
 * 文件说明：RabbitMQ 恢复监视器，检测本实例广播消费者的恢复情况并向本实例聊天连接补发一次同步信号。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ 恢复监视器。
 *
 * <p>背景：站内消息正文只写数据库，跨实例靠 MQ 广播“需要同步”的信号、客户端再 REST 补拉。
 * 如果 MQ 中断期间有消息提交，广播会丢失；broker 恢复后即使 WebSocket 一直在线，客户端也收不到
 * 任何提示，界面就停在旧数据上。
 *
 * <p>本类补上这条恢复路径：监听连接工厂的中断/重建事件，在本实例的广播队列与消费者真正恢复后，
 * 给本实例已连接的聊天用户各发一次 {@code {"type":"sync","reason":"mq-recovered"}}，客户端据此
 * 自动补拉消息、摘要、未读与已读状态。恢复判定只看本实例（队列存在且消费者已注册），不依赖
 * 另一条 MQ 广播；重复回调通过 {@link MqRecoveryState} 去重，每次中断只通知一次。
 *
 * <p>检查只在“尚未就绪”期间进行，并使用指数退避（500ms → 15s），就绪后停止调度，
 * 不做常驻高频轮询。
 *
 * RabbitMQ 恢复监视器，检测本实例广播消费者的恢复情况并向本实例聊天连接补发一次同步信号。
 * <p>主要协作依赖：{@code ConnectionFactory connectionFactory}；{@code RabbitListenerEndpointRegistry registry}；{@code ChatRealtimeGateway chat}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class MqRecoveryWatcher {

  private static final Logger log = LoggerFactory.getLogger(MqRecoveryWatcher.class);

  private final ConnectionFactory connectionFactory;
  private final ObjectProvider<AmqpAdmin> admin;
  private final RabbitListenerEndpointRegistry registry;
  private final ChatRealtimeGateway chat;
  private final Queue eventQueue;
  private final long maxDelayMillis;
  private final MqRecoveryState state = new MqRecoveryState();
  private final AtomicBoolean checking = new AtomicBoolean();
  private final ScheduledExecutorService scheduler =
      Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mq-recovery");
        thread.setDaemon(true);
        return thread;
      });
  private volatile ScheduledFuture<?> pending;
  private int attempts;

  /**
   * 创建监视器并注册连接事件；连接建立或断开时都会触发一次就绪检查。
   *
   * @param connectionFactory RabbitMQ 连接工厂
   * @param admin 用于读取队列消费者数量的管理接口
   * @param registry 监听容器注册表
   * @param chat 站内消息实时网关
   * @param eventQueue 本实例的匿名广播队列
   * @param maxDelayMillis 检查失败时的最大重试间隔，单位毫秒
   */
  public MqRecoveryWatcher(
      ConnectionFactory connectionFactory,
      ObjectProvider<AmqpAdmin> admin,
      RabbitListenerEndpointRegistry registry,
      ChatRealtimeGateway chat,
      @Qualifier("mqEventQueue") Queue eventQueue,
      @Value("${app.mq.readiness-check-millis:15000}") long maxDelayMillis) { // 初始化MqRecoveryWatcher，保存依赖或初始数据。
    this.connectionFactory = connectionFactory;
    this.admin = admin;
    this.registry = registry;
    this.chat = chat;
    this.eventQueue = eventQueue;
    this.maxDelayMillis = Math.max(1000L, maxDelayMillis);
    connectionFactory.addConnectionListener(new ConnectionListener() {
      /**
       * 连接建立（含 broker 恢复后的重建）：尽快确认本实例消费者是否已经注册。
       *
       * @param connection 新建的连接
       */
      @Override public void onCreate(Connection connection) { // 连接建立（含 broker 恢复后的重建）：尽快确认本实例消费者是否已经注册。
        scheduleCheck(100L);
      }

      /**
       * 连接断开：只有“原本已就绪”的断开才算一次新的中断，避免探测性连接关闭反复推进代数。
       *
       * @param connection 已关闭的连接
       */
      @Override public void onClose(Connection connection) { // 连接断开：只有“原本已就绪”的断开才算一次新的中断，避免探测性连接关闭反复推进代数。
        if (state.ready()) {
          long epoch = state.connectionLost();
          log.warn("RabbitMQ 连接中断（epoch={}），恢复后会自动向本实例聊天连接补发同步信号", epoch);
        }
        scheduleCheck(nextDelay());
      }
    });
  }

  /**
   * 应用就绪后做一次启动检查：若 MQ 早已可用，也要补发一次同步，覆盖启动前的空档。
   */
  @EventListener(ApplicationReadyEvent.class)
  public void checkOnStartup() { // 应用就绪后做一次启动检查：若 MQ 早已可用，也要补发一次同步，覆盖启动前的空档。
    scheduleCheck(300L);
  }

  /** 合并重复调度：已有待执行的检查时不再新增。 */
  private synchronized void scheduleCheck(long delay) { // 合并重复调度：已有待执行的检查时不再新增。
    if (pending != null && !pending.isDone()) return;
    pending = scheduler.schedule(this::check, Math.max(0L, delay), TimeUnit.MILLISECONDS);
  }

  /** 单线程执行检查，避免连接回调与退避定时器并发探测。包级可见便于单元测试直接驱动。 */
  void check() { // 单线程执行检查，避免连接回调与退避定时器并发探测。
    if (!checking.compareAndSet(false, true)) return;
    // 当前任务自身就是 pending：运行期间 isDone() 仍为 false，若不清空，失败分支的重新调度会被合并逻辑吞掉，
    // 探测就只跑一次、永远等不到 broker 恢复。
    pending = null;
    try {
      long observed = state.epoch();
      // 直接以“本实例广播队列是否存在消费者”作为唯一就绪条件：读取队列信息本身就会访问 broker，
      // broker 不可用时抛异常即为未就绪，避免额外创建探测连接导致连接监听器自我抖动。
      startConsumersIfNeeded();
      if (!consumersReady()) {
        scheduleCheck(nextDelay());
        return;
      }
      if (state.markReady(observed)) {
        attempts = 0;
        log.info("RabbitMQ 广播消费者已就绪（epoch={}），向本实例已连接的聊天用户发送恢复同步信号", observed);
        try {
          chat.broadcastRecovery();
        } catch (RuntimeException error) {
          log.warn("恢复同步信号发送失败，等待连接重建后重试：{}", error.getMessage());
          state.connectionLost();
          scheduleCheck(nextDelay());
        }
      }
    } finally {
      checking.set(false);
    }
  }

  /** 启动 broker 时可能晚于应用启动：监听容器未运行时补一次启动。 */
  private void startConsumersIfNeeded() { // 启动 broker 时可能晚于应用启动：监听容器未运行时补一次启动。
    try {
      boolean stopped = registry.getListenerContainers().stream().anyMatch(container -> !container.isRunning());
      if (stopped) registry.start();
    } catch (RuntimeException error) {
      log.warn("启动 MQ 监听容器失败，等待下一次探测：{}", error.getMessage());
    }
  }

  /** 就绪条件：本实例的匿名广播队列存在且至少有一个消费者，说明绑定与监听容器都已恢复。 */
  private boolean consumersReady() { // 就绪条件：本实例的匿名广播队列存在且至少有一个消费者，说明绑定与监听容器都已恢复。
    AmqpAdmin amqp = admin.getIfAvailable();
    if (amqp == null) return false;
    try {
      QueueInformation info = amqp.getQueueInfo(eventQueue.getName());
      return info != null && info.getConsumerCount() > 0;
    } catch (Exception error) {
      log.debug("读取广播队列消费者失败：{}", error.getMessage());
      return false;
    }
  }

  /** 指数退避：500ms、1s、2s、4s、8s，上限由配置决定。 */
  private synchronized long nextDelay() { // 指数退避：500ms、1s、2s、4s、8s，上限由配置决定。
    long delay = 500L << Math.min(attempts, 5);
    attempts++;
    return Math.min(delay, maxDelayMillis);
  }

  /** 关闭调度线程，避免应用停止后仍在探测。 */
  @PreDestroy
  void shutdown() { // 关闭调度线程，避免应用停止后仍在探测。
    scheduler.shutdownNow();
  }
}
