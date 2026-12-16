/**
 * 文件说明：消息队列发布组件，在事务提交后发送任务通知及业务事件广播，发送失败时记录告警。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.EventBroadcast;
import com.kaoyan.ai.model.event.dto.JobQueued;

import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.job.JobService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 消息发布器。
 *
 * <p>两种消息：
 *
 * <ul>
 * <li>任务投递：JobService 把任务写进 jobs 表后发出 {@link JobQueued}，本类在事务提交之后才真正投递，
 * 避免消费方读到尚未提交的任务行。
 * <li>事件广播：EventService 把事件写进 event_outbox 后调用 {@link #broadcastEvent}，让其他实例
 * 立即把事件推给自己本地的 SSE 连接。
 * </ul>
 *
 * <p>broker 不可用时只记一条告警：任务仍会被数据库轮询捡起来，事件仍会被 1 秒轮询补推，业务不受影响。
 *
 * 消息队列发布组件，在事务提交后发送任务通知及业务事件广播，发送失败时记录告警。
 * <p>主要协作依赖：{@code MqProperties props}；{@code ObjectProvider<RabbitTemplate> template}。</p>
 */
@Component
public class MqPublisher {

  private static final Logger log = LoggerFactory.getLogger(MqPublisher.class);

  private final MqProperties props;
  private final ObjectProvider<RabbitTemplate> template;

  /**
   * 创建MqPublisher实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param props 消息队列运行配置
   * @param template 可选 RabbitMQ 消息发送模板
   */
  public MqPublisher(MqProperties props, ObjectProvider<RabbitTemplate> template) { // 初始化MqPublisher，保存依赖或初始数据。
    this.props = props;
    this.template = template;
  }

  /**
   * 任务创建事务提交后再投递，保证消费方一定能读到这条 jobs 记录。
   * 监听任务入队应用事件，在数据库提交后把任务标识发送到任务交换机。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param message 对外或日志使用的错误说明
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onJobQueued(JobQueued message) { // 任务创建事务提交后再投递，保证消费方一定能读到这条 jobs 记录。
    send(props.getJobExchange(), props.getJobRoutingKey(), message, "任务投递 " + message.jobId());
  }

  /**
   * 事件写入 outbox 后广播给所有实例；本地实例也会收到自己发的这条消息，重复推送由游标去重。
   * 发布用户事件标识供其他实例刷新 SSE，事件正文仍从数据库 outbox 获取。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param eventId 数据库事件序号
   */
  public void broadcastEvent(String user, String eventId) { // 事件写入 outbox 后广播给所有实例。
    Runnable publish = () -> send(props.getEventExchange(), props.getEventRoutingKey(),
        new EventBroadcast(user, eventId), "事件广播 " + eventId);
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        /**
         * 将消息发送注册到事务提交之后，无事务时直接执行，避免回滚产生外部通知。
         */
        @Override public void afterCommit() { // 将消息发送注册到事务提交之后，无事务时直接执行，避免回滚产生外部通知。
           publish.run(); }
      });
    } else publish.run();
  }

  /**
   * 在业务数据已提交后广播刷新信号，使各实例更新站内消息订阅。
   *
   * @param ignored 仅用于触发刷新或回调的事件，无需读取其正文
   */
  @org.springframework.context.event.EventListener
  public void onBusinessChanged(com.kaoyan.ai.infrastructure.cache.BusinessDataChanged ignored) { // 在业务数据已提交后广播刷新信号，使各实例更新站内消息订阅。
    // 此事件已经在数据库提交后发布，不能再登记一个已过期的事务同步。
    send(props.getEventExchange(), props.getEventRoutingKey(), new EventBroadcast("*", "changed"), "消息中心变更");
  }

  /**
   * 检查 MQ 开关和模板可用性后发送消息，失败只记录告警，由数据库轮询兜底。
   *
   * @param exchange 消息目标交换机
   * @param routingKey 发送消息使用的路由键
   * @param payload 待保存或推送的 JSON 负载
   * @param what 日志中描述的消息或操作类型
   */
  private void send(String exchange, String routingKey, Object payload, String what) { // 检查 MQ 开关和模板可用性后发送消息，失败只记录告警，由数据库轮询兜底。
    if (!props.isEnabled()) return;
    RabbitTemplate rabbit = template.getIfAvailable();
    if (rabbit == null) return;
    try {
      // 关联 id 带上业务说明：broker 未确认时，监视器与日志能直接看出是哪类消息没落盘。
      CorrelationData correlation = new CorrelationData(UUID.randomUUID() + "|" + what);
      correlation.getFuture().orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).whenComplete((confirm, failure) -> {
        if (failure != null || !confirm.isAck() || correlation.getReturned() != null)
          log.warn("MQ 发布未确认或被退回：{}，由数据库轮询兜底", what);
      });
      rabbit.convertAndSend(exchange, routingKey, payload, correlation);
    } catch (Exception e) {
      log.warn("消息队列不可用，{} 改由数据库轮询兜底：{}", what, e.getMessage());
    }
  }
}
