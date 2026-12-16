/**
 * 文件说明：考试截止时间定时处理器，由服务端扫描并关闭到期考试，避免依赖浏览器计时。
 */
package com.kaoyan.ai.service.exam.impl;

import com.kaoyan.ai.service.exam.ExamDeadlineService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.dispatch.DomainDispatcher;
import java.time.Instant;
import java.util.Map;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 截止时间由服务端执行，关闭浏览器也不会延长考试。
 * 考试截止时间定时处理器，由服务端扫描并关闭到期考试，避免依赖浏览器计时。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code DomainDispatcher domain}；{@code TransactionTemplate tx}。</p>
 */
@Component
public class ExamDeadlineServiceImpl implements ExamDeadlineService {
  private final RecordRepository db;
  private final DomainDispatcher domain;
  private final TransactionTemplate tx;

  /**
   * 创建ExamDeadlineService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param domain 业务操作分派器
   * @param manager Spring 事务管理器，用于以编程方式建立数据库事务边界
   */
  public ExamDeadlineServiceImpl(
      RecordRepository db, DomainDispatcher domain, PlatformTransactionManager manager) { // 初始化ExamDeadlineService，保存依赖或初始数据。
    this.db = db;
    this.domain = domain;
    this.tx = new TransactionTemplate(manager);
  }

  /**
   * 定时扫描已超过服务端截止时间的考试并关闭会话，阻止继续作答。
   * <p>调度触发：{@code fixedDelay = 5000}。</p>
   */
  @Scheduled(fixedDelay = 5000)
  public void closeExpired() { // 定时扫描已超过服务端截止时间的考试并关闭会话，阻止继续作答。
    var rows =
        db.scan("exam_sessions", "user", "session");
    for (var row : rows) {
      var s = row.path("session");
      if (!s.path("status").asText().equals("in_progress")
          || Instant.parse(s.path("deadlineAt").asText()).isAfter(Instant.now())) continue;
      tx.executeWithoutResult(
          status -> {
            String user = row.path("user").asText(), sid = s.path("id").asText();
            db.lockOwner(user);
            ObjectNode current = db.get("exam_sessions", sid, user);
            if (current.path("status").asText().equals("in_progress"))
              domain.execute(
                  "op061",
                  new DomainContext(
                      user, Map.of("id", sid), obj(), obj("version", current.get("version"))));
          });
    }
  }
}
