/**
 * 文件说明：真实 RabbitMQ 消费、重试死信、广播及事务提交后发布的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.EventBroadcast;
import com.kaoyan.ai.model.event.dto.JobQueued;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.job.JobWorker;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 可选的真实 broker 验证，使用专用测试容器和端口，不接触开发队列。
 * 真实 RabbitMQ 消费、重试死信、广播及事务提交后发布的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code RabbitTemplate rabbit}；{@code AmqpAdmin admin}；{@code MqProperties properties}；{@code MqPublisher publisher}；{@code PlatformTransactionManager transactions}；{@code JobWorker worker}；{@code EventService events}。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_RABBITMQ_TESTS", matches = "true")
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:rabbitdelivery;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.seed-local=false", "app.cache.redis-enabled=false", "app.mq.enabled=true",
    "spring.rabbitmq.port=${RABBITMQ_TEST_PORT:25672}", "app.cache.warmup-tables=",
    "app.mq.job-queue=kaoyan.verification.job", "app.mq.job-exchange=kaoyan.verification.jobs"
})
class RabbitDeliveryIntegrationTests {
  @Autowired RabbitTemplate rabbit;
  @Autowired AmqpAdmin admin;
  @Autowired MqProperties properties;
  @Autowired MqPublisher publisher;
  @Autowired PlatformTransactionManager transactions;
  @MockBean JobWorker worker;
  @MockBean EventService events;

  /**
   * 清理真实消息队列测试创建的队列、连接或消息状态。
   */
  @BeforeEach void clean() { // 清理真实消息队列测试创建的队列、连接或消息状态。
     admin.purgeQueue(properties.getDeadLetterQueue(), false); }

  /**
   * 验证生产消息能被真实消费者执行。
   */
  @Test void 生产消息能被真实消费者执行() { // 验证生产消息能被真实消费者执行。
    String job = UUID.randomUUID().toString();
    publisher.onJobQueued(new JobQueued("test-user", job));
    verify(worker, timeout(8000)).executeFromQueue("test-user", job);
  }

  /**
   * 验证业务失败重试三次后进入死信队列。
   */
  @Test void 业务失败重试三次后进入死信队列() { // 验证业务失败重试三次后进入死信队列。
    String job = UUID.randomUUID().toString();
    doThrow(new IllegalStateException("simulated business failure")).when(worker).executeFromQueue("test-user", job);
    publisher.onJobQueued(new JobQueued("test-user", job));
    Object failed = rabbit.receiveAndConvert(properties.getDeadLetterQueue(), 12000);
    assertEquals(new JobQueued("test-user", job), failed);
    verify(worker, times(3)).executeFromQueue("test-user", job);
  }

  /**
   * 验证广播到每个实例的独立队列。
   */
  @Test void 广播到每个实例的独立队列() { // 验证广播到每个实例的独立队列。
    var second = new AnonymousQueue();
    admin.declareQueue(second);
    admin.declareBinding(BindingBuilder.bind(second).to(new TopicExchange(properties.getEventExchange()))
        .with(properties.getEventRoutingKey()));
    try {
      publisher.broadcastEvent("broadcast-user", "event-1");
      assertEquals(new EventBroadcast("broadcast-user", "event-1"), rabbit.receiveAndConvert(second.getName(), 5000));
      verify(events, timeout(5000)).deliverToUser("broadcast-user");
      publisher.onBusinessChanged(new com.kaoyan.ai.infrastructure.cache.BusinessDataChanged());
      verify(events, timeout(5000).atLeastOnce()).deliver();
    } finally { admin.deleteQueue(second.getName()); }
  }

  /**
   * 验证无法路由的消息会收到退回且发布确认可等待。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 无法路由的消息会收到退回且发布确认可等待() throws Exception { // 验证无法路由的消息会收到退回且发布确认可等待。
    String exchange = "test.unroutable." + UUID.randomUUID();
    admin.declareExchange(new DirectExchange(exchange));
    try {
      var correlation = new CorrelationData(UUID.randomUUID().toString());
      rabbit.convertAndSend(exchange, "no-binding", new JobQueued("test", "missing"), correlation);
      assertTrue(correlation.getFuture().get(5, TimeUnit.SECONDS).isAck());
      assertNotNull(correlation.getReturned(), "broker 接受发布，但没有匹配队列时必须退回");
      assertEquals(312, correlation.getReturned().getReplyCode());
    } finally { admin.deleteExchange(exchange); }
  }

  /**
   * 验证事务回滚不广播提交后才广播。
   */
  @Test void 事务回滚不广播提交后才广播() { // 验证事务回滚不广播提交后才广播。
    var tx = new TransactionTemplate(transactions);
    tx.executeWithoutResult(status -> {
      publisher.broadcastEvent("rollback-user", "event-rollback");
      verify(events, never()).deliverToUser("rollback-user");
      status.setRollbackOnly();
    });
    tx.executeWithoutResult(status -> {
      publisher.broadcastEvent("commit-user", "event-commit");
      verify(events, never()).deliverToUser("commit-user");
    });
    verify(events, timeout(5000)).deliverToUser("commit-user");
    verify(events, never()).deliverToUser("rollback-user");
  }
}
