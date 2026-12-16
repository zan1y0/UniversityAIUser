/**
 * 文件说明：绑定 app.analytics.rabbit 配置，保存行为事件队列的交换机、队列、路由与死信参数。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 行为事件队列配置（前缀 app.analytics.rabbit）。
 *
 * <p>默认 {@code enabled=false}：事件直接写库，不建立任何 MQ 连接，行为和没有队列时完全一致。
 * 开启后一次投递会扇出到两条队列：{@code events} 由应用自己消费落库，{@code flink} 交给实时计算，
 * 两者互不抢占，等价于 Kafka 的多个消费组。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.analytics.rabbit")
public class BehaviorRabbitProperties {

  /**
   * 总开关；true 时声明拓扑并启用发布与消费。
   */
  private boolean enabled = false;

  /**
   * 行为事件交换机（topic）。
   */
  private String exchange = "kaoyan.behavior.exchange";

  /**
   * 行为事件路由键。
   */
  private String routingKey = "behavior.event";

  /**
   * 应用侧落库队列。
   */
  private String eventQueue = "kaoyan.behavior.events";

  /**
   * 实时计算侧队列，供 Flink 作业独立消费。
   */
  private String flinkQueue = "kaoyan.behavior.flink";

  /**
   * 死信交换机。
   */
  private String deadLetterExchange = "kaoyan.behavior.dlx";

  /**
   * 死信队列，保存重试后仍失败的消息。
   */
  private String deadLetterQueue = "kaoyan.behavior.dlq";

  /**
   * 死信路由键。
   */
  private String deadLetterRoutingKey = "behavior.dead";

  /**
   * 读取队列启用开关。
   *
   * @return true 表示启用发布与消费
   */
  public boolean isEnabled() { // 读取队列启用开关。
    return enabled;
  }

  /**
   * 设置队列启用开关，供配置绑定使用。
   *
   * @param enabled 功能开关
   */
  public void setEnabled(boolean enabled) { // 设置队列启用开关，供配置绑定使用。
    this.enabled = enabled;
  }

  /**
   * 读取交换机名称。
   *
   * @return 交换机名称
   */
  public String getExchange() { // 读取交换机名称。
    return exchange;
  }

  /**
   * 设置交换机名称，供配置绑定使用。
   *
   * @param exchange 交换机名称
   */
  public void setExchange(String exchange) { // 设置交换机名称，供配置绑定使用。
    this.exchange = exchange;
  }

  /**
   * 读取路由键。
   *
   * @return 路由键
   */
  public String getRoutingKey() { // 读取路由键。
    return routingKey;
  }

  /**
   * 设置路由键，供配置绑定使用。
   *
   * @param routingKey 路由键
   */
  public void setRoutingKey(String routingKey) { // 设置路由键，供配置绑定使用。
    this.routingKey = routingKey;
  }

  /**
   * 读取应用侧落库队列名称。
   *
   * @return 队列名称
   */
  public String getEventQueue() { // 读取应用侧落库队列名称。
    return eventQueue;
  }

  /**
   * 设置应用侧落库队列名称，供配置绑定使用。
   *
   * @param eventQueue 队列名称
   */
  public void setEventQueue(String eventQueue) { // 设置应用侧落库队列名称，供配置绑定使用。
    this.eventQueue = eventQueue;
  }

  /**
   * 读取实时计算侧队列名称。
   *
   * @return 队列名称
   */
  public String getFlinkQueue() { // 读取实时计算侧队列名称。
    return flinkQueue;
  }

  /**
   * 设置实时计算侧队列名称，供配置绑定使用。
   *
   * @param flinkQueue 队列名称
   */
  public void setFlinkQueue(String flinkQueue) { // 设置实时计算侧队列名称，供配置绑定使用。
    this.flinkQueue = flinkQueue;
  }

  /**
   * 读取死信交换机名称。
   *
   * @return 死信交换机名称
   */
  public String getDeadLetterExchange() { // 读取死信交换机名称。
    return deadLetterExchange;
  }

  /**
   * 设置死信交换机名称，供配置绑定使用。
   *
   * @param deadLetterExchange 死信交换机名称
   */
  public void setDeadLetterExchange(String deadLetterExchange) { // 设置死信交换机名称，供配置绑定使用。
    this.deadLetterExchange = deadLetterExchange;
  }

  /**
   * 读取死信队列名称。
   *
   * @return 死信队列名称
   */
  public String getDeadLetterQueue() { // 读取死信队列名称。
    return deadLetterQueue;
  }

  /**
   * 设置死信队列名称，供配置绑定使用。
   *
   * @param deadLetterQueue 死信队列名称
   */
  public void setDeadLetterQueue(String deadLetterQueue) { // 设置死信队列名称，供配置绑定使用。
    this.deadLetterQueue = deadLetterQueue;
  }

  /**
   * 读取死信路由键。
   *
   * @return 死信路由键
   */
  public String getDeadLetterRoutingKey() { // 读取死信路由键。
    return deadLetterRoutingKey;
  }

  /**
   * 设置死信路由键，供配置绑定使用。
   *
   * @param deadLetterRoutingKey 死信路由键
   */
  public void setDeadLetterRoutingKey(String deadLetterRoutingKey) { // 设置死信路由键，供配置绑定使用。
    this.deadLetterRoutingKey = deadLetterRoutingKey;
  }
}
