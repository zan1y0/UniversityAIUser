/**
 * 文件说明：学习提醒定时服务，检查用户提醒设置及相关学习状态，生成需要发送的提醒事件。
 */
package com.kaoyan.ai.service.study.impl;

import com.kaoyan.ai.service.study.ReminderService;
import com.kaoyan.ai.service.study.StudySupervisionService;

import com.kaoyan.ai.repository.record.RecordRepository;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 学习提醒定时服务，检查用户提醒设置及相关学习状态，生成需要发送的提醒事件。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code StudySupervisionService supervision}；{@code TransactionTemplate tx}。</p>
 */
@Component
public class ReminderServiceImpl implements ReminderService {
  private final RecordRepository db;
  private final StudySupervisionService supervision;
  private final TransactionTemplate tx;

  /**
   * 创建ReminderService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param supervision 学习督促业务服务
   * @param manager Spring 事务管理器，用于以编程方式建立数据库事务边界
   */
  public ReminderServiceImpl(
      RecordRepository db, StudySupervisionService supervision, PlatformTransactionManager manager) { // 初始化ReminderService，保存依赖或初始数据。
    this.db = db;
    this.supervision = supervision;
    this.tx = new TransactionTemplate(manager);
  }

  /**
   * 定时检查用户提醒条件和学习状态，生成符合时间和去重规则的提醒。
   * <p>调度触发：{@code fixedDelay = 60000}。</p>
   */
  @Scheduled(fixedDelay = 60000)
  public void remind() { // 定时检查用户提醒条件和学习状态，生成符合时间和去重规则的提醒。
    for (var row : db.scan("plans", "user", "plan")) {
      var plan = row.path("plan");
      if (!plan.path("status").asText().equals("active")) continue;
      String user = row.path("user").asText();
      String planId = plan.path("id").asText();
      tx.executeWithoutResult(status -> {
        db.lockOwner(user);
        supervision.scan(user, db.get("plans", planId, user), Instant.now());
      });
    }
  }
}
