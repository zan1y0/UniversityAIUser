/**
 * 文件说明：绑定 app.mq 配置，集中保存消息队列开关、交换机、队列、路由及死信相关参数。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 消息队列配置（前缀 app.mq）。
 *
 * <p>默认 {@code enabled=false}：没装 RabbitMQ 的机器完全不建立连接，后台任务仍然由数据库轮询执行，
 * 行为与引入 MQ 之前完全一致。开启后 jobs 表依旧是任务状态的唯一事实来源，MQ 只负责“立即唤醒”和
 * “跨实例广播”，所以 broker 挂掉只会退化为轮询，不会丢任务。
 *
 * 绑定 app.mq 配置，集中保存消息队列开关、交换机、队列、路由及死信相关参数。
 */
@Component
@ConfigurationProperties(prefix = "app.mq")
public class MqProperties {

  /**
   * 总开关；true 时才会声明队列、启动消费者并投递消息。
   */
  private boolean enabled = false;

  /**
   * 任务投递交换机（direct）。
   */
  private String jobExchange = "kaoyan.job.exchange";

  /**
   * 任务队列；消费失败重试耗尽后进入死信队列。
   */
  private String jobQueue = "kaoyan.job.queue";

  /**
   * 任务投递路由键。
   */
  private String jobRoutingKey = "job.queued";

  /**
   * 死信交换机。
   */
  private String deadLetterExchange = "kaoyan.dlx";

  /**
   * 死信队列，保存重试后仍失败的消息，便于人工排查。
   */
  private String deadLetterQueue = "kaoyan.job.dlq";

  /**
   * 死信路由键。
   */
  private String deadLetterRoutingKey = "job.dead";

  /**
   * 事件广播交换机（topic）。
   */
  private String eventExchange = "kaoyan.event.exchange";

  /**
   * 事件广播路由键。
   */
  private String eventRoutingKey = "event.broadcast";

  /**
   * 群聊消息跨实例广播路由键；与事件广播共用 topic 交换机，各实例用独立匿名队列接收。
   */
  private String groupChatRoutingKey = "group-chat.broadcast";

  /**
   * MQ 开启时数据库兜底扫描的间隔（毫秒）。
   */
  private long safetyScanMillis = 30_000L;

  /**
   * 队列深度与死信量的采样间隔（毫秒），也是健康检查明细的刷新周期。
   */
  private long monitorIntervalMillis = 30_000L;

  /**
   * 任务队列深度告警阈值：达到后记录告警日志，提示扩容消费者或排查慢任务。
   */
  private int alertDepth = 100;

  /**
   * 死信队列告警阈值：默认 0，出现第一条死信即告警；死信不做自动重投，需人工处理。
   */
  private int alertDlqDepth = 0;

  /**
   * 消费者是否已经连上 broker 并启动；broker 不可用时保持 false，任务退回高频数据库轮询。
   */
  private volatile boolean consumerActive = false;

  /**
   * 读取消息队列启用开关，决定是否连接代理和参与消息发布消费。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean isEnabled() { // 读取消息队列启用开关，决定是否连接代理和参与消息发布消费。
    return enabled;
  }

  /**
   * 设置消息队列启用开关，供配置绑定或结果映射使用。
   *
   * @param enabled 功能开关
   */
  public void setEnabled(boolean enabled) { // 设置消息队列启用开关，供配置绑定或结果映射使用。
    this.enabled = enabled;
  }

  /**
   * 读取任务交换机名称，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getJobExchange() { // 读取任务交换机名称，供映射、序列化或配置使用。
    return jobExchange;
  }

  /**
   * 设置任务交换机名称，供配置绑定或结果映射使用。
   *
   * @param jobExchange 后台任务交换机名称
   */
  public void setJobExchange(String jobExchange) { // 设置任务交换机名称，供配置绑定或结果映射使用。
    this.jobExchange = jobExchange;
  }

  /**
   * 读取任务队列名称，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getJobQueue() { // 读取任务队列名称，供映射、序列化或配置使用。
    return jobQueue;
  }

  /**
   * 设置任务队列名称，供配置绑定或结果映射使用。
   *
   * @param jobQueue 后台任务队列名称
   */
  public void setJobQueue(String jobQueue) { // 设置任务队列名称，供配置绑定或结果映射使用。
    this.jobQueue = jobQueue;
  }

  /**
   * 读取任务消息路由键，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getJobRoutingKey() { // 读取任务消息路由键，供映射、序列化或配置使用。
    return jobRoutingKey;
  }

  /**
   * 设置任务消息路由键，供配置绑定或结果映射使用。
   *
   * @param jobRoutingKey 任务通知路由键
   */
  public void setJobRoutingKey(String jobRoutingKey) { // 设置任务消息路由键，供配置绑定或结果映射使用。
    this.jobRoutingKey = jobRoutingKey;
  }

  /**
   * 读取死信交换机名称，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getDeadLetterExchange() { // 读取死信交换机名称，供映射、序列化或配置使用。
    return deadLetterExchange;
  }

  /**
   * 设置死信交换机名称，供配置绑定或结果映射使用。
   *
   * @param deadLetterExchange 死信交换机名称
   */
  public void setDeadLetterExchange(String deadLetterExchange) { // 设置死信交换机名称，供配置绑定或结果映射使用。
    this.deadLetterExchange = deadLetterExchange;
  }

  /**
   * 读取死信队列名称，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getDeadLetterQueue() { // 读取死信队列名称，供映射、序列化或配置使用。
    return deadLetterQueue;
  }

  /**
   * 设置死信队列名称，供配置绑定或结果映射使用。
   *
   * @param deadLetterQueue 死信队列名称
   */
  public void setDeadLetterQueue(String deadLetterQueue) { // 设置死信队列名称，供配置绑定或结果映射使用。
    this.deadLetterQueue = deadLetterQueue;
  }

  /**
   * 读取死信路由键，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getDeadLetterRoutingKey() { // 读取死信路由键，供映射、序列化或配置使用。
    return deadLetterRoutingKey;
  }

  /**
   * 设置死信路由键，供配置绑定或结果映射使用。
   *
   * @param deadLetterRoutingKey 死信路由键
   */
  public void setDeadLetterRoutingKey(String deadLetterRoutingKey) { // 设置死信路由键，供配置绑定或结果映射使用。
    this.deadLetterRoutingKey = deadLetterRoutingKey;
  }

  /**
   * 读取事件广播交换机名称，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getEventExchange() { // 读取事件广播交换机名称，供映射、序列化或配置使用。
    return eventExchange;
  }

  /**
   * 设置事件广播交换机名称，供配置绑定或结果映射使用。
   *
   * @param eventExchange 跨实例事件交换机名称
   */
  public void setEventExchange(String eventExchange) { // 设置事件广播交换机名称，供配置绑定或结果映射使用。
    this.eventExchange = eventExchange;
  }

  /**
   * 读取事件广播路由键，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getEventRoutingKey() { // 读取事件广播路由键，供映射、序列化或配置使用。
    return eventRoutingKey;
  }

  /**
   * 设置事件广播路由键，供配置绑定或结果映射使用。
   *
   * @param eventRoutingKey 事件广播路由键
   */
  public void setEventRoutingKey(String eventRoutingKey) { // 设置事件广播路由键，供配置绑定或结果映射使用。
    this.eventRoutingKey = eventRoutingKey;
  }

  /**
   * 读取群聊消息广播路由键。
   *
   * @return 群聊消息广播路由键
   */
  public String getGroupChatRoutingKey() {
    return groupChatRoutingKey;
  }

  /**
   * 设置群聊消息广播路由键。
   *
   * @param groupChatRoutingKey 群聊消息广播路由键
   */
  public void setGroupChatRoutingKey(String groupChatRoutingKey) {
    this.groupChatRoutingKey = groupChatRoutingKey;
  }

  /**
   * 读取数据库兜底扫描间隔毫秒数，供映射、序列化或配置使用。
   *
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public long getSafetyScanMillis() { // 读取数据库兜底扫描间隔毫秒数，供映射、序列化或配置使用。
    return safetyScanMillis;
  }

  /**
   * 设置数据库兜底扫描间隔毫秒数，供配置绑定或结果映射使用。
   *
   * @param safetyScanMillis 数据库兜底扫描间隔，单位毫秒
   */
  public void setSafetyScanMillis(long safetyScanMillis) { // 设置数据库兜底扫描间隔毫秒数，供配置绑定或结果映射使用。
    this.safetyScanMillis = safetyScanMillis;
  }

  /**
   * 读取队列深度采样间隔，供映射、序列化或配置使用。
   *
   * @return 采样间隔，单位毫秒
   */
  public long getMonitorIntervalMillis() { // 读取队列深度采样间隔。
    return monitorIntervalMillis;
  }

  /**
   * 设置队列深度采样间隔，供配置绑定使用。
   *
   * @param monitorIntervalMillis 采样间隔，单位毫秒
   */
  public void setMonitorIntervalMillis(long monitorIntervalMillis) { // 设置队列深度采样间隔。
    this.monitorIntervalMillis = monitorIntervalMillis;
  }

  /**
   * 读取任务队列深度告警阈值。
   *
   * @return 队列中允许的待消费消息数上限
   */
  public int getAlertDepth() { // 读取任务队列深度告警阈值。
    return alertDepth;
  }

  /**
   * 设置任务队列深度告警阈值。
   *
   * @param alertDepth 队列中允许的待消费消息数上限
   */
  public void setAlertDepth(int alertDepth) { // 设置任务队列深度告警阈值。
    this.alertDepth = alertDepth;
  }

  /**
   * 读取死信队列告警阈值。
   *
   * @return 死信允许的条数上限，0 表示出现死信即告警
   */
  public int getAlertDlqDepth() { // 读取死信队列告警阈值。
    return alertDlqDepth;
  }

  /**
   * 设置死信队列告警阈值。
   *
   * @param alertDlqDepth 死信允许的条数上限，0 表示出现死信即告警
   */
  public void setAlertDlqDepth(int alertDlqDepth) { // 设置死信队列告警阈值。
    this.alertDlqDepth = alertDlqDepth;
  }

  /**
   * 读取消费者是否已连接并启动；false 时数据库兜底轮询保持高频。
   *
   * @return 消费者是否可用
   */
  public boolean isConsumerActive() { // 读取消费者是否已连接并启动。
    return consumerActive;
  }

  /**
   * 标记消费者已成功连接并启动，供兜底轮询降频。
   */
  public void markConsumerActive() { // 标记消费者已成功连接并启动，供兜底轮询降频。
    this.consumerActive = true;
  }
}
