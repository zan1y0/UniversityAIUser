/**
 * 文件说明：任务消费者完成执行后才返回给监听容器的确认时序的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import com.kaoyan.ai.model.event.dto.JobQueued;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.service.job.JobWorker;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

/**
 * 任务消费者完成执行后才返回给监听容器的确认时序的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 */
class JobQueueListenerTests {
  /**
   * 验证任务完成前监听器不能返回供容器提前确认。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void 任务完成前监听器不能返回供容器提前确认() throws Exception { // 验证任务完成前监听器不能返回供容器提前确认。
    JobWorker worker = mock(JobWorker.class);
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    doAnswer(invocation -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); return null; })
        .when(worker).executeFromQueue("u", "j");
    var thread = Executors.newSingleThreadExecutor();
    try {
      var result = thread.submit(() -> new JobQueueListener(worker).onJobQueued(new JobQueued("u", "j")));
      try {
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        assertFalse(result.isDone());
      } finally { release.countDown(); }
      result.get(2, TimeUnit.SECONDS);
    } finally { thread.shutdownNow(); }
  }
}
