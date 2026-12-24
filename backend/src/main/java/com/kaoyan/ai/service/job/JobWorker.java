/**
 * 文件说明：后台任务统一执行器，承接数据库轮询和 MQ 消费，通过任务抢占、去重及状态迁移协调模型调用和结果落库。
 */
package com.kaoyan.ai.service.job;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.messaging.rabbit.MqProperties;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.dispatch.DomainDispatcher;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.practice.PartialScoringException;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 后台任务统一执行器，承接数据库轮询和 MQ 消费，通过任务抢占、去重及状态迁移协调模型调用和结果落库。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code DomainDispatcher domain}；{@code EventService events}；{@code ContractRegistry contract}；{@code TransactionTemplate tx}；{@code Semaphore slots}；{@code Set<String> active}；{@code ExecutorService executor}。</p>
 */
@Component
public class JobWorker {
  private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

  private final RecordRepository db;
  private final DomainDispatcher domain;
  private final EventService events;
  private final ContractRegistry contract;
  private final TransactionTemplate tx;
  private final MqProperties mq;
  private volatile long lastScanAt;
  private final Semaphore slots = new Semaphore(2);
  private final Set<String> active = ConcurrentHashMap.newKeySet();
  private final ExecutorService executor =
      Executors.newFixedThreadPool(
          2,
          r -> {
            Thread t = new Thread(r, "study-job");
            t.setDaemon(true);
            return t;
          });

  /**
   * 创建JobWorker实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param domain 业务操作分派器
   * @param events 持久化事件发布和 SSE 推送服务
   * @param contract OpenAPI 契约注册及校验组件
   * @param manager Spring 事务管理器，用于以编程方式建立数据库事务边界
   * @param mq 消息队列发布组件
   */
  public JobWorker(
      RecordRepository db,
      DomainDispatcher domain,
      EventService events,
      ContractRegistry contract,
      PlatformTransactionManager manager,
      MqProperties mq) { // 初始化JobWorker，保存依赖或初始数据。
    this.db = db;
    this.domain = domain;
    this.events = events;
    this.contract = contract;
    this.tx = new TransactionTemplate(manager);
    this.mq = mq;
  }

  /**
   * 定期读取数据库中待执行任务并分派执行，作为消息队列关闭或故障时的兜底入口。
   * <p>调度触发：{@code fixedDelay = 500}。</p>
   */
  // 【答辩】MQ 挂了靠这里兜底：定时扫数据库 queued 任务；MQ 正常时 30 秒一次，MQ 异常时 500ms 一次。
  @Scheduled(fixedDelay = 500)
  public void poll() { // 定期读取数据库中待执行任务并分派执行，作为消息队列关闭或故障时的兜底入口。
    long now = System.currentTimeMillis();
    // MQ 消费者已连上 broker 后任务由消费者立即触发，轮询降级为兜底（默认 30 秒扫一次）；
    // broker 不可用或消费者未启动时保持 500ms 高频扫描，不能让任务停在 queued。
    if (mq.isEnabled() && mq.isConsumerActive() && now - lastScanAt < mq.getSafetyScanMillis()) return;
    lastScanAt = now;
    if (active.size() >= 2) return;
    var rows =
        db.queuedJobs();
    for (JsonNode row : rows) {
      JsonNode job = row.get("job");
      if (!job.path("status").asText().equals("queued")) continue;
      String jid = job.path("id").asText();
      if (active.size() >= 2) break;
      dispatch(row.path("owner").asText(), jid);
    }
  }

  /**
   * 任务执行的唯一入口：轮询和 MQ 消费者都走这里。
   *
   * <p>同一实例内用 jobId 去重；跨实例靠 {@link #run} 里的事务抢占（只有把 queued 改成 running 成功的那次会执行），
   * 所以消息重复投递、或多个实例同时收到同一条消息都是安全的。
   *
   * <p>此入口用于数据库兜底；线程池满时保留 queued 状态等待下次扫描。MQ 使用同步执行入口等待结果。
   *
   * 在实例内按任务标识去重，将待执行任务交给后台执行线程。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param jid 后台任务 ID
   */
  public void dispatch(String user, String jid) { // 任务执行的唯一入口：轮询和 MQ 消费者都走这里。
    if (active.size() >= 2) {
      log.info("任务线程池已满，job={} 留给下一次兜底扫描", jid);
      return;
    }
    if (!slots.tryAcquire()) return;
    if (!active.add(jid)) { slots.release(); return; }
    try {
      executor.execute(
          () -> {
            try {
              run(user, jid, false);
            } finally {
              active.remove(jid);
              slots.release();
            }
          });
    } catch (RejectedExecutionException e) {
      active.remove(jid);
      slots.release();
    }
  }

  /**
   * MQ 消费线程等待业务事务完成后才返回，容器据此 ACK；失败向容器传播。
   * 接收 MQ 消费入口并执行同一任务流程，等待处理完成后再让消费者返回。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param jid 后台任务 ID
   */
  // 【答辩】MQ 消费入口：消费者同步调用这里，执行完才返回 ACK；重复消息在 run() 里用数据库状态+version 抢占去重。
  public void executeFromQueue(String user, String jid) { // MQ 消费线程等待业务事务完成后才返回，容器据此 ACK。
    try { slots.acquire(); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("消费被中断", e); }
    if (!active.add(jid)) { slots.release(); return; }
    try { run(user, jid, true); }
    finally { active.remove(jid); slots.release(); }
  }

  /**
   * 通过数据库状态和版本抢占任务，执行模型或业务处理，保存完成或失败状态并发布事件。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param jid 后台任务 ID
   * @param mqDelivery 是否由 MQ 入口同步等待任务执行
   */
  private void run(String user, String jid, boolean mqDelivery) { // 通过数据库状态和版本抢占任务，执行模型或业务处理，保存完成或失败状态并发布事件。
    Boolean started =
        tx.execute(
            s -> {
              db.lockOwner(user);
              ObjectNode job = db.get("jobs", jid, user);
              String status = job.path("status").asText();
              if (mqDelivery && status.equals("failed"))
                throw new org.springframework.amqp.AmqpRejectAndDontRequeueException("任务已经失败");
              if (status.equals("running"))
                throw new IllegalStateException("任务仍处于 running 状态，请检查执行进程或死信消息");
              if (!status.equals("queued") && !(mqDelivery && status.equals("failed_retryable"))) return false;
              int v = job.path("version").asInt();
              job.put("status", "running");
              job.put("version", v + 1);
              job.put("updatedAt", now());
              db.update("jobs", jid, user, job, v);
              return true;
            });
    if (!Boolean.TRUE.equals(started)) return;
    ObjectNode command = db.get("job_commands", jid, user);
    Map<String, String> paths = new HashMap<>();
    command
        .path("paths")
        .fields()
        .forEachRemaining(e -> paths.put(e.getKey(), e.getValue().asText()));
    DomainContext c = new DomainContext(user, paths, command.get("query"), command.get("body"));
    try {
      String op = command.path("operation").asText();
      JsonNode modelResult =
          domain.requiresModel(op) ? domain.complete(op, c, db.get("jobs", jid, user)) : null;
      tx.executeWithoutResult(
          s -> {
            db.lockOwner(user);
            ObjectNode job = db.get("jobs", jid, user);
            if (job.path("status").asText().equals("cancelled")) return;
            JsonNode result =
                modelResult == null
                    ? domain.complete(op, c, job)
                    : domain.persistModelResult(op, c, modelResult);
            int v = job.path("version").asInt();
            job.put("status", "completed");
            job.put("version", v + 1);
            job.put("progress", 100);
            job.set("result", result);
            job.putNull("error");
            job.put("updatedAt", now());
            if (job.path("resourceId").isNull()) {
              if (result.has("id")) job.set("resourceId", result.get("id"));
              else if (result.has("plan")) job.set("resourceId", result.path("plan").get("id"));
            }
            contract.model("Job", job);
            db.update("jobs", jid, user, job, v);
            String resource =
                job.path("resourceId").isNull() ? jid : job.path("resourceId").asText();
            events.publish(
                user,
                "ai.completed",
                resource,
                job.path("version").asInt(),
                obj(
                    "jobId",
                    jid,
                    "messageId",
                    job.path("kind").asText().equals("qa") ? resource : null,
                    "resultUrl",
                    job.get("resultUrl")));
            if (result.path("kind").asText().equals("examScore")
                && result.path("scoringStatus").asText().equals("completed")) {
              String eid =
                  events.publish(
                      user,
                      "exam.scored",
                      resource,
                      result.path("version").asInt(),
                      obj(
                          "sessionId",
                          resource,
                          "scoreSnapshotId",
                          result.get("scoreSnapshotId"),
                          "resultUrl",
                          "/api/v1/mock-exams/sessions/" + resource + "/result"));
              events.notify(user, "exam.scored", resource, "模考批改完成", "查看评分及薄弱知识点。", eid);
            }
          });
    } catch (Exception e) {
      tx.executeWithoutResult(
          s -> {
            db.lockOwner(user);
            ObjectNode job = db.get("jobs", jid, user);
            if (job.path("status").asText().equals("cancelled")) return;
            boolean retry =
                e instanceof PartialScoringException
                    || e instanceof ApiException a && (a.status() == 503 || a.status() == 504);
            String code =
                e instanceof ApiException a
                        && Set.of("DEPENDENCY_UNAVAILABLE", "PROVIDER_TIMEOUT").contains(a.code())
                    ? a.code()
                    : e instanceof ApiException ? "VALIDATION_FAILED" : "INTERNAL_ERROR";
            String message = e instanceof ApiException ? e.getMessage() : "任务执行失败，请查询服务日志";
            ObjectNode error = obj("code", code, "message", message, "retryable", retry);
            int v = job.path("version").asInt();
            job.put("status", retry ? "failed_retryable" : "failed");
            job.put("version", v + 1);
            job.put("updatedAt", now());
            job.set("error", error);
            db.update("jobs", jid, user, job, v);
            String resource =
                job.path("resourceId").isNull() ? jid : job.path("resourceId").asText();
            if (job.path("kind").asText().equals("qa")) {
              ObjectNode m = db.get("qa_messages", resource, user);
              int mv = m.path("version").asInt();
              m.put("status", retry ? "failed_retryable" : "failed");
              m.put("version", mv + 1);
              db.update("qa_messages", resource, user, m, mv);
            }
            if (job.path("kind").asText().equals("interviewReport")) {
              ObjectNode report = db.get("interview_reports", resource, user);
              int rv = report.path("version").asInt();
              report.put("status", retry ? "failed_retryable" : "failed");
              report.put("version", rv + 1);
              db.update("interview_reports", resource, user, report, rv);
            }
            if (e instanceof PartialScoringException partial)
              domain.persistModelResult("op061", c, partial.partial());
            if (job.path("kind").asText().equals("examScore")) {
              ObjectNode r = db.get("exam_results", resource, user);
              int rv = r.path("version").asInt();
              r.put("scoringStatus", retry ? "failed_retryable" : "failed");
              r.put("version", rv + 1);
              db.update("exam_results", resource, user, r, rv);
            }
            events.publish(
                user,
                "job.failed",
                resource,
                job.path("version").asInt(),
                obj("jobId", jid, "error", error));
          });
      if (mqDelivery) throw new IllegalStateException("后台任务执行失败", e);
    }
  }

  /**
   * 应用停止时关闭后台任务执行线程池，避免线程资源泄漏。
   */
  @jakarta.annotation.PreDestroy
  public void shutdown() { // 应用停止时关闭后台任务执行线程池，避免线程资源泄漏。
    executor.shutdownNow();
  }
}
