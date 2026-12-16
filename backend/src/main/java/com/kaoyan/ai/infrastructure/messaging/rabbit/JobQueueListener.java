/**
 * 文件说明：后台任务队列消费者，将任务通知交给 JobWorker 执行，完成处理后才返回给监听容器。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.JobQueued;

import com.kaoyan.ai.service.job.JobWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 任务队列消费者：收到 JobQueued 后交给 JobWorker 执行。
 *
 * <p>消费与轮询共用 JobWorker 的事务执行逻辑，同实例内按 jobId 去重，跨实例靠数据库的
 * 行锁 + 版本号抢占（只有一个实例能把 queued 改成 running），因此重复投递是安全的。
 *
 * 后台任务队列消费者，将任务通知交给 JobWorker 执行，完成处理后才返回给监听容器。
 * <p>主要协作依赖：{@code JobWorker worker}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class JobQueueListener {

  private static final Logger log = LoggerFactory.getLogger(JobQueueListener.class);

  private final JobWorker worker;

  /**
   * 创建JobQueueListener实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param worker 后台任务统一执行器
   */
  public JobQueueListener(JobWorker worker) { // 初始化JobQueueListener，保存依赖或初始数据。
    this.worker = worker;
  }

  /**
   * 接收队列任务通知并交给统一任务执行器，执行处理完成后再返回。
   *
   * @param message 对外或日志使用的错误说明
   */
  @RabbitListener(queues = "${app.mq.job-queue:kaoyan.job.queue}")
  public void onJobQueued(JobQueued message) { // 接收队列任务通知并交给统一任务执行器，执行处理完成后再返回。
    log.info("收到任务投递消息：job={} user={}", message.jobId(), message.userId());
    worker.executeFromQueue(message.userId(), message.jobId());
  }
}
