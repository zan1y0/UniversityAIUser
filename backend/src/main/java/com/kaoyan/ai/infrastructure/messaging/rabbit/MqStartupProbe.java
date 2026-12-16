/**
 * 文件说明：RabbitMQ 启动与恢复探测器，连接可用后启动监听容器，连接失败时定期重试。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 启动时探测 RabbitMQ：连得上才启动消费者；连不上只记一条告警，之后每分钟重试一次。
 *
 * <p>消费容器配置成 auto-startup=false，由本类统一启动。这样“开了开关但 broker 没起”的机器
 * 不会每 5 秒刷一屏连接失败堆栈；broker 稍后启动也能自动接上，不用重启应用。
 *
 * RabbitMQ 启动与恢复探测器，连接可用后启动监听容器，连接失败时定期重试。
 * <p>主要协作依赖：{@code ConnectionFactory connectionFactory}；{@code RabbitListenerEndpointRegistry registry}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class MqStartupProbe {

  private static final Logger log = LoggerFactory.getLogger(MqStartupProbe.class);

  private final ConnectionFactory connectionFactory;
  private final RabbitListenerEndpointRegistry registry;
  private final MqProperties properties;
  private final long retryMillis;
  private volatile boolean started;

  /**
   * 创建MqStartupProbe实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param connectionFactory RabbitMQ 连接工厂
   * @param registry 监听容器注册表或动态配置注册器
   * @param properties 消息队列配置，用于标记消费者已启动
   * @param retryMillis 消息代理重连检查间隔，单位毫秒
   */
  public MqStartupProbe(
      ConnectionFactory connectionFactory,
      RabbitListenerEndpointRegistry registry,
      MqProperties properties,
      @Value("${app.mq.probe-interval-millis:60000}") long retryMillis) { // 初始化MqStartupProbe，保存依赖或初始数据。
    this.connectionFactory = connectionFactory;
    this.registry = registry;
    this.properties = properties;
    this.retryMillis = retryMillis;
  }

  /**
   * 应用启动时探测消息代理并尝试启动监听容器。
   */
  @EventListener(ApplicationReadyEvent.class)
  public void probeOnStartup() { // 应用启动时探测消息代理并尝试启动监听容器。
    String error = tryStart();
    if (error != null) {
      log.warn(
          "RabbitMQ 暂不可用（{}），本次不启动 MQ 消费者：任务仍由数据库兜底扫描，事件仍由 1 秒轮询推送；"
              + "broker 起来后每 {} 毫秒自动重试",
          error,
          retryMillis);
    }
  }

  /**
   * broker 晚于应用启动时，靠这个定时器自动接上。
   * 定期重新检测代理连接，恢复后启动尚未运行的监听容器。
   * <p>调度触发：{@code fixedDelayString = "${app.mq.probe-interval-millis:60000}"}。</p>
   */
  @Scheduled(fixedDelayString = "${app.mq.probe-interval-millis:60000}")
  public void retry() { // broker 晚于应用启动时，靠这个定时器自动接上。
    if (!started) tryStart();
  }

  /**
   * 建立探测连接并启动消费者，连接失败时控制告警并等待下次重试。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String tryStart() { // 建立探测连接并启动消费者，连接失败时控制告警并等待下次重试。
    if (started) return null;
    try (Connection ignored = connectionFactory.createConnection()) {
      registry.start();
      properties.markConsumerActive();
      started = true;
      log.info("RabbitMQ 已连接，任务投递与事件广播消费者已启动");
      return null;
    } catch (Exception e) {
      return e.getMessage();
    }
  }
}
