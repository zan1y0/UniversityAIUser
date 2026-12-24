/**
 * 文件说明：答疑业务服务，维护问答会话和消息，构建模型所需上下文并准备待处理问题。
 */
package com.kaoyan.ai.service.qa.impl;

import com.kaoyan.ai.service.qa.QaService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 答疑业务服务，维护问答会话和消息，构建模型所需上下文并准备待处理问题。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}。</p>
 */
@Service("qaService")
public class QaServiceImpl implements QaService {
  /** 未选学科时的占位值：契约要求 subjectId 是 UUID，这里用全零 UUID 表示「通用答疑」。 */
  private static final String NO_SUBJECT = "00000000-0000-0000-0000-000000000000";

  /**
   * 消息按业务顺序排列：先按创建时间，同一轮内按上下文版本，再保证提问在回复之前。
   * <p>MySQL 的 {@code created_at} 列只精确到秒，同一轮插入的提问与回复会撞在同一秒，
   * 仅靠 {@code ORDER BY created_at,id} 时两者顺序由随机 UUID 决定，所以这里必须显式排序。</p>
   */
  private static final Comparator<ObjectNode> MESSAGE_ORDER =
      Comparator.comparing(QaServiceImpl::createdAt)
          .thenComparingInt(m -> m.path("contextVersion").asInt())
          .thenComparingInt(m -> "user".equals(m.path("role").asText()) ? 0 : 1)
          .thenComparing(m -> m.path("id").asText(""));

  private final RecordRepository db;
  private final CatalogService catalog;

  /**
   * 创建QaService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   */
  public QaServiceImpl(RecordRepository db, CatalogService catalog) { // 初始化QaService，保存依赖或初始数据。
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
      case "op037" -> {
        // 答疑不要求先选院校专业：带 subjectId 时校验学科存在，不带时记为空学科（全零 UUID）。
        if (c.body().hasNonNull("subjectId")) catalog.subject(c.b("subjectId"));
        String conversationSubject =
            c.body().hasNonNull("subjectId") ? c.b("subjectId") : NO_SUBJECT;
        ObjectNode conversation =
            obj(
                "id",
                id(),
                "subjectId",
                conversationSubject,
                "contextVersion",
                1,
                "createdAt",
                now(),
                "updatedAt",
                now());
        db.create("conversations", conversation.path("id").asText(), c.user(), conversation);
        yield conversation;
      }
      case "op040" -> {
        db.get("conversations", c.path("id"), c.user());
        yield page(conversationMessages(c), c.query());
      }
      case "op041" -> db.get("qa_messages", c.path("id"), c.user());
      case "op042" -> {
        ObjectNode m = db.get("qa_messages", c.path("id"), c.user());
        version(m, c.integer("version"));
        if (!Set.of("queued", "running").contains(m.path("status").asText()))
          throw ApiException.state("该消息已结束");
        int v = m.path("version").asInt();
        m.put("status", "cancelled");
        m.put("version", v + 1);
        db.update("qa_messages", c.path("id"), c.user(), m, v);
        for (ObjectNode job : db.list("jobs", c.user()))
          if (job.path("resourceId").asText().equals(c.path("id"))
              && Set.of("queued", "running").contains(job.path("status").asText())) {
            int jv = job.path("version").asInt();
            job.put("status", "cancelled");
            job.put("version", jv + 1);
            job.put("updatedAt", now());
            db.update("jobs", job.path("id").asText(), c.user(), job, jv);
          }
        yield m;
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 校验问答会话和输入内容，准备待模型处理的消息记录及上下文版本。
   * <p>业务拒绝：VERSION_CONFLICT：会话上下文已更新，请刷新消息。</p>
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  // 【答辩】答疑业务关键：同一会话串行（有 queued/running 就拒绝）、校验会话归属和 contextVersion、创建 user/assistant 两条消息。
  public ObjectNode prepareMessage(DomainContext c) { // 校验问答会话和输入内容，准备待模型处理的消息记录及上下文版本。
    for (ObjectNode m : db.list("qa_messages", c.user()))
      if (m.path("conversationId").asText().equals(c.path("id"))
          && Set.of("queued", "running").contains(m.path("status").asText()))
        throw ApiException.state("请等待上一条回复完成或先停止回复");
    ObjectNode conversation = db.get("conversations", c.path("id"), c.user());
    String conversationSubject = conversation.path("subjectId").asText("");
    if (!conversationSubject.isBlank() && !NO_SUBJECT.equals(conversationSubject))
      require(conversationSubject.equals(c.b("subjectId")), "追问科目不能改变");
    int cv = conversation.path("contextVersion").asInt();
    if (cv != c.integer("contextVersion"))
      throw new ApiException(409, "VERSION_CONFLICT", "会话上下文已更新，请刷新消息");
    String text = c.body().has("text") ? c.b("text") : c.b("confirmedText");
    if (c.body().has("recognitionId")) {
      ObjectNode recognition = db.get("recognitions", c.b("recognitionId"), c.user());
      String recognitionSubject = recognition.path("subjectId").asText("");
      if (!recognitionSubject.isBlank() && !NO_SUBJECT.equals(recognitionSubject))
        require(recognitionSubject.equals(c.b("subjectId")), "识别记录科目不匹配");
    }
    int recordVersion =
        db.version("conversations", c.path("id"), c.user());
    conversation.put("contextVersion", cv + 1);
    conversation.put("updatedAt", now());
    db.update("conversations", c.path("id"), c.user(), conversation, recordVersion);
    ObjectNode input =
        obj(
            "id",
            id(),
            "conversationId",
            c.path("id"),
            "role",
            "user",
            "inputText",
            text,
            "status",
            "completed",
            "guidance",
            null,
            "contextVersion",
            cv + 1,
            "version",
            1,
            "createdAt",
            now());
    db.create("qa_messages", input.path("id").asText(), c.user(), input);
    ObjectNode output =
        obj(
            "id",
            id(),
            "conversationId",
            c.path("id"),
            "role",
            "assistant",
            "inputText",
            text,
            "status",
            "queued",
            "guidance",
            null,
            "contextVersion",
            cv + 1,
            "version",
            1,
            "createdAt",
            now());
    db.create("qa_messages", output.path("id").asText(), c.user(), output);
    return output;
  }

  /**
   * 整理当前会话历史和引用信息，构造模型答疑所需上下文。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String context(DomainContext c) { // 整理当前会话历史和引用信息，构造模型答疑所需上下文。
    StringBuilder text = new StringBuilder();
    for (ObjectNode m : conversationMessages(c)) {
      text.append(m.path("role").asText())
          .append(": ")
          .append(m.path("inputText").asText())
          .append('\n');
      if (!m.path("guidance").isNull()) text.append(m.path("guidance")).append('\n');
    }
    return text.substring(Math.max(0, text.length() - 24000));
  }

  /** 读取当前会话的消息，并按稳定的业务顺序返回。 */
  private List<ObjectNode> conversationMessages(DomainContext c) {
    return db.list("qa_messages", c.user()).stream()
        .filter(m -> m.path("conversationId").asText().equals(c.path("id")))
        .sorted(MESSAGE_ORDER)
        .toList();
  }

  /** 解析消息创建时间；历史脏数据无法解析时视为最早，保证排序不抛异常。 */
  private static Instant createdAt(ObjectNode message) {
    try {
      return Instant.parse(message.path("createdAt").asText(""));
    } catch (DateTimeParseException error) {
      return Instant.EPOCH;
    }
  }
}
