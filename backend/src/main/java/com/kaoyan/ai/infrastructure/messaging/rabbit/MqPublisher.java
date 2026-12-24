/**
 * 文件说明：消息队列发布组件，在事务提交后发送任务通知及业务事件广播，发送失败时记录告警。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.EventBroadcast;
import com.kaoyan.ai.model.event.dto.GroupMessageBroadcast;
import com.kaoyan.ai.model.event.dto.JobQueued;

import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.job.JobService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 消息发布器。
 *事务提交后才投递、broker 确认（ack/nack/returned）、失败降级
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
  // 步骤 1：保存配置和发送模板。模板用 ObjectProvider 延迟取，因为 MQ 没开时这个 Bean 根本不存在，构造时直接注入会让启动失败。
  public MqPublisher(
      MqProperties props,
      @Qualifier("mqRabbitTemplate") ObjectProvider<RabbitTemplate> template) { // 初始化MqPublisher，保存依赖或初始数据。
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
  // 步骤 2：任务行写进 jobs 表后，等事务真正提交再投递。
  // 为什么必须提交后才发：消费方用的是另一条数据库连接，提交前它按 jobId 查不到这行，会把任务当成不存在直接跳过。
  // fallbackExecution = true：调用方没有事务时也照常发送，避免非事务场景下消息永远发不出去。
  // 【答辩】防丢失关键：AFTER_COMMIT 保证数据库提交后才发 MQ；发送时等 broker confirm，失败只告警，由数据库轮询兜底。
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
  // 步骤 3：广播“有新事件”，只发 userId + eventId，正文留在 event_outbox 表里让各实例自己查。
  public void broadcastEvent(String user, String eventId) { // 事件写入 outbox 后广播给所有实例。
    Runnable publish = () -> send(props.getEventExchange(), props.getEventRoutingKey(),
        new EventBroadcast(user, eventId), "事件广播 " + eventId);
    // 步骤 4：有事务就登记到 afterCommit，没有事务就直接发。
    // 为什么这样写：事务一旦回滚，别的实例不该收到“有新事件”的通知，否则会去查一条并不存在的记录。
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
   * 群聊消息提交后广播到所有实例；各实例只向本机在线的群成员连接推送完整正文，
   * 来源实例收到自己的回环消息时会忽略。广播失败只记告警，在线客户端可通过同步信号和数据库历史补拉。
   *
   * @param message 群聊广播消息
   */
  public void broadcastGroupMessage(GroupMessageBroadcast message) {
    send(props.getEventExchange(), props.getGroupChatRoutingKey(), message,
        "群聊广播 " + message.message().id());
  }

  /**
   * 在业务数据已提交后广播刷新信号，使各实例更新站内消息订阅。
   *
   * @param ignored 仅用于触发刷新或回调的事件，无需读取其正文
   */
  // 步骤 5：业务数据已经提交（这个事件就是在提交后发的），所以直接广播一条“消息中心变了”的通用信号，让各实例刷新本地订阅。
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
  // 步骤 6：所有消息的统一出口：先看总开关，再看发送模板在不在，缺一个就直接跳过。
  // 为什么可以这样静默跳过：MQ 在这里只是加速通道，任务和事件的真实数据已经在数据库里，轮询会把它们捡起来。
  private void send(String exchange, String routingKey, Object payload, String what) { // 检查 MQ 开关和模板可用性后发送消息，失败只记录告警，由数据库轮询兜底。
    // 步骤 7：总开关关了（app.mq.enabled=false）就什么都不做，连接和队列都不会建。
    if (!props.isEnabled()) return;
    // 步骤 8：模板拿不到说明 RabbitMQ 没启用或没连上，直接返回，交给数据库轮询兜底。
    RabbitTemplate rabbit = template.getIfAvailable();
    if (rabbit == null) return;
    try {
      // 关联 id 带上业务说明：broker 未确认时，监视器与日志能直接看出是哪类消息没落盘。
      // 步骤 9：构造一条关联数据（CorrelationData），它跟着消息一起发出去，broker 的确认回调拿到的就是同一个对象。
      // 步骤 10：等 broker 的发布确认，最多等 10 秒。
      // ack = 交换机已收下；nack = broker 明确没接住；getReturned() 非空 = 交换机收到了但没有队列匹配、消息被退回（模板开了 mandatory 才有退回）。
      // 超时一直没回调，同样按“未确认”处理——拿不到确认就不能认为消息已经落盘。
      CorrelationData correlation = new CorrelationData(UUID.randomUUID() + "|" + what);
      correlation.getFuture().orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).whenComplete((confirm, failure) -> {
        // 上面三种情况都不算成功，只记一条告警：不重发、不抛异常。重发会造成重复投递，真正的兜底是 jobs / event_outbox 表的轮询。
        if (failure != null || !confirm.isAck() || correlation.getReturned() != null)
          log.warn("MQ 发布未确认或被退回：{}，由数据库轮询兜底", what);
      });
      // 步骤 11：交给客户端异步发送。这行返回只代表“已经交给客户端了”，不代表 broker 收到，结果以上面的回调为准。
      rabbit.convertAndSend(exchange, routingKey, payload, correlation);
    } catch (Exception e) {
      // 步骤 12：连不上 broker 这类同步异常在这里吞掉，只记告警。
      // 为什么业务不跟着失败：业务数据早已提交，轮询会补上这一次投递；让用户因为 MQ 抖动看到失败反而是错的。
      log.warn("消息队列不可用，{} 改由数据库轮询兜底：{}", what, e.getMessage());
    }
  }
}
