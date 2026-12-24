/**
 * 文件说明：复试面试业务服务，管理面试准备数据和面试会话，检查进行状态并完成会话。
 */
package com.kaoyan.ai.service.interview.impl;

import com.kaoyan.ai.service.interview.InterviewService;
import com.kaoyan.ai.service.interview.InterviewSummaries;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import org.springframework.stereotype.Service;

/**
 * 复试面试业务服务，管理面试准备数据和面试会话，检查进行状态并完成会话。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}。</p>
 */
@Service("interviewService")
public class InterviewServiceImpl implements InterviewService {
  private final RecordRepository db;
  private final CatalogService catalog;

  /**
   * 创建InterviewService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   */
  public InterviewServiceImpl(RecordRepository db, CatalogService catalog) { // 初始化InterviewService，保存依赖或初始数据。
    this.db = db;
    this.catalog = catalog;
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    return switch (op) {
      case "op065" -> {
        catalog.program(c.b("programId"));
        ObjectNode question =
            obj(
                "id",
                id(),
                "text",
                c.b("mode").equals("english")
                    ? "Please introduce yourself and explain your research interests."
                    : c.b("mode").equals("pressure")
                        ? "如果你的研究方案被否定，你会如何定位问题并改进？"
                        : "请介绍你的专业背景，并说明一个你最熟悉的项目。",
                "audioFileId",
                null);
        ObjectNode interview =
            obj(
                "id",
                id(),
                "programId",
                c.b("programId"),
                "mode",
                c.b("mode"),
                "language",
                c.b("language"),
                "duration",
                c.integer("duration"),
                "status",
                "in_progress",
                "firstQuestion",
                question,
                "version",
                1,
                "createdAt",
                now());
        db.create("interviews", interview.path("id").asText(), c.user(), interview);
        yield interview;
      }
      case "op068" -> {
        JsonNode stored = db.get("interview_reports", c.path("id"), c.user());
        yield stored instanceof ObjectNode report ? InterviewSummaries.withSummary(report) : stored;
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 确认面试会话处于进行状态，拒绝对已结束或不可用会话继续提交。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   */
  // 【答辩】复试业务关键：ensureRunning 校验进行中和时长；finish 校验 version 且拒绝在有未完成追问时结束，避免空报告。
  public void ensureRunning(DomainContext c) { // 确认面试会话处于进行状态，拒绝对已结束或不可用会话继续提交。
    ObjectNode i = db.get("interviews", c.path("id"), c.user());
    if (!i.path("status").asText().equals("in_progress")) throw ApiException.state("复试训练已结束");
    require(
        java.time.Instant.parse(i.path("createdAt").asText())
            .plusSeconds(i.path("duration").asInt())
            .isAfter(java.time.Instant.now()),
        "复试训练时间已结束");
  }

  /**
   * 结束当前用户面试会话并保存最终状态。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   */
  // 【答辩】结束复试：校验进行中状态和版本，检查是否还有未完成追问任务，然后创建 queued 状态的报告。
  public void finish(DomainContext c) { // 结束当前用户面试会话并保存最终状态。
    ObjectNode i = db.get("interviews", c.path("id"), c.user());
    version(i, c.integer("version"));
    if (!i.path("status").asText().equals("in_progress")) throw ApiException.state("复试训练已结束");
    // 追问是异步写入的：还有排队中或正在生成的追问轮次就结束，会生成空报告并把会话锁成 finished，必须先拦住。
    boolean pendingTurn =
        db.list("jobs", c.user()).stream()
            .filter(job -> "interviewTurn".equals(job.path("kind").asText()))
            .filter(job -> c.path("id").equals(job.path("resourceId").asText()))
            .anyMatch(job -> java.util.Set.of("queued", "running").contains(job.path("status").asText()));
    if (pendingTurn) throw ApiException.state("上一轮回答的追问仍在生成，请等待完成后再结束复试");
    int v = i.path("version").asInt();
    i.put("status", "finished");
    i.put("version", v + 1);
    db.update("interviews", c.path("id"), c.user(), i, v);
    ObjectNode report =
        obj(
            "kind",
            "interviewReport",
            "interviewId",
            c.path("id"),
            "status",
            "queued",
            "turns",
            arr(),
            "dimensions",
            arr(),
            "summary",
            null,
            "englishSuggestions",
            arr(),
            "rubricVersion",
            "interview-v1",
            "version",
            1);
    db.create("interview_reports", c.path("id"), c.user(), report);
  }
}
