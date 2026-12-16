/**
 * 文件说明：后台任务恢复组件，处理应用重启前未结束的任务并发布状态变化，避免任务永久停留在运行状态。
 */
package com.kaoyan.ai.service.job;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.event.EventService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 单机本地运行：恢复重启前未结束的任务，避免永久停留在 running。
 * 后台任务恢复组件，处理应用重启前未结束的任务并发布状态变化，避免任务永久停留在运行状态。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code EventService events}。</p>
 */
@Component
public class JobRecovery {
  private final RecordRepository db;
  private final EventService events;

  /**
   * 创建JobRecovery实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public JobRecovery(RecordRepository db, EventService events) { // 初始化JobRecovery，保存依赖或初始数据。
    this.db = db;
    this.events = events;
  }

  /**
   * 恢复应用重启前未结束的后台任务，避免状态永久停留在运行中。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   */
  @EventListener(ApplicationReadyEvent.class)
  @Transactional
  public void recover() { // 恢复应用重启前未结束的后台任务，避免状态永久停留在运行中。
    for (var row :
        db.scan("jobs", "user", "job")) {
      ObjectNode job = (ObjectNode) row.get("job");
      if (!job.path("status").asText().equals("running")) continue;
      String user = row.path("user").asText();
      db.lockOwner(user);
      int v = job.path("version").asInt();
      ObjectNode error =
          obj(
              "code",
              "DEPENDENCY_UNAVAILABLE",
              "message",
              "服务已重启，该任务需重新提交；已保存的数据仍可恢复。",
              "retryable",
              true);
      job.put("status", "failed_retryable");
      job.put("version", v + 1);
      job.put("updatedAt", now());
      job.set("error", error);
      db.update("jobs", job.path("id").asText(), user, job, v);
      String resource = job.path("resourceId").asText();
      String table =
          job.path("kind").asText().equals("qa")
              ? "qa_messages"
              : job.path("kind").asText().equals("examScore")
                  ? "exam_results"
                  : job.path("kind").asText().equals("interviewReport")
                      ? "interview_reports"
                      : null;
      if (table != null) {
        ObjectNode n = db.get(table, resource, user);
        int nv = n.path("version").asInt();
        n.put(table.equals("exam_results") ? "scoringStatus" : "status", "failed_retryable");
        n.put("version", nv + 1);
        db.update(table, resource, user, n, nv);
      }
      if (job.path("resourceId").isNull()) resource = job.path("id").asText();
      events.publish(
          user,
          "job.failed",
          resource,
          job.path("version").asInt(),
          obj("jobId", job.get("id"), "error", error));
    }
  }
}
