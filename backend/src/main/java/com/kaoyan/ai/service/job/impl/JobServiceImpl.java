/**
 * 文件说明：后台任务业务入口，将异步操作持久化为任务并发布入队通知，按用户查询任务状态。
 */
package com.kaoyan.ai.service.job.impl;

import com.kaoyan.ai.service.job.JobService;
import com.kaoyan.ai.service.job.JobWorker;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.model.event.dto.JobQueued;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 后台任务业务入口，将异步操作持久化为任务并发布入队通知，按用户查询任务状态。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code ApplicationEventPublisher publisher}。</p>
 */
@Service("jobService")
public class JobServiceImpl implements JobService {
  private final RecordRepository db;
  private final ApplicationEventPublisher publisher;

  /**
   * 创建JobService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param publisher Spring 应用事件发布器
   */
  public JobServiceImpl(RecordRepository db, ApplicationEventPublisher publisher) { // 初始化JobService，保存依赖或初始数据。
    this.db = db;
    this.publisher = publisher;
  }

  /**
   * 创建持久化后台任务，记录操作、用户、输入和关联资源，并在事务提交后发布入队通知。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param kind 后台任务或资源的业务种类
   * @param c 领域请求上下文，包含用户及请求参数
   * @param resource 异步任务关联的业务资源标识
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  // 【答辩】异步任务防丢失第一步：先写 jobs/job_commands（status=queued），事务提交后再由 AFTER_COMMIT 事件发 MQ。
  public ObjectNode enqueue(String op, String kind, DomainContext c, String resource) { // 创建持久化后台任务，记录操作、用户、输入和关联资源，并在事务提交后发布入队通知。
    if (db.list("jobs", c.user()).stream()
            .filter(j -> java.util.Set.of("queued", "running").contains(j.path("status").asText()))
            .count()
        >= 20)
      throw new com.kaoyan.ai.common.exception.ApiException(429, "RATE_LIMITED", "待处理任务过多，请等待已有任务完成");
    String jid = id(), url = "/api/v1/jobs/" + jid;
    ObjectNode job =
        obj(
            "id",
            jid,
            "kind",
            kind,
            "status",
            "queued",
            "version",
            1,
            "progress",
            0,
            "resourceId",
            resource,
            "resultUrl",
            url,
            "result",
            null,
            "error",
            null,
            "createdAt",
            now(),
            "updatedAt",
            now());
    db.create("jobs", jid, c.user(), job);
    db.create(
        "job_commands",
        jid,
        c.user(),
        obj(
            "jobId",
            jid,
            "operation",
            op,
            "paths",
            c.paths(),
            "query",
            c.query(),
            "body",
            c.body()));
    // 任务行已写入，事务提交后再投递到 MQ（MqPublisher 里用 AFTER_COMMIT 监听），
    // 消费方读到的任务一定是已提交的；MQ 不可用时仍由 JobWorker 轮询兜底。
    publisher.publishEvent(new JobQueued(c.user(), jid));
    return obj("jobId", jid, "status", "queued", "resultUrl", url, "resourceId", resource);
  }

  /**
   * 读取当前用户拥有的任务状态和结果，避免通过任务 ID 查询他人任务。
   *
   * @param uid 当前用户 ID
   * @param jid 后台任务 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode get(String uid, String jid) { // 读取当前用户拥有的任务状态和结果，避免通过任务 ID 查询他人任务。
    return db.get("jobs", jid, uid);
  }
}
