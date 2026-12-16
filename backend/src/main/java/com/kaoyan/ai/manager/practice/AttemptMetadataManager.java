/**
 * 文件说明：作答元数据辅助组件，校验答案和时长并补充题目关联信息，统一训练记录中的证据字段。
 */
package com.kaoyan.ai.manager.practice;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 作答元数据辅助组件，校验答案和时长并补充题目关联信息，统一训练记录中的证据字段。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}。</p>
 */
@Service
public class AttemptMetadataManager {
  private static final List<String> FIELDS =
      List.of("knowledgeId", "subjectId", "knowledgeVersion", "difficultyGrade");
  public static final int MAX_DURATION_MS = 24 * 60 * 60 * 1000;
  private final RecordRepository db;

  /**
   * 创建AttemptMetadata实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   */
  public AttemptMetadataManager(RecordRepository db) { // 初始化AttemptMetadata，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 判断作答结构是否包含有效答案，区分空作答与实际提交。
   *
   * @param answer 用户提交的答案
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public static boolean hasAnswer(JsonNode answer) { // 判断作答结构是否包含有效答案，区分空作答与实际提交。
    return switch (answer.path("kind").asText()) {
      case "text" -> !answer.path("content").asText().isBlank();
      case "multipleChoice" -> answer.path("optionIds").isArray() && !answer.path("optionIds").isEmpty();
      case "singleChoice" -> !answer.path("optionId").asText().isBlank();
      case "numeric" -> !answer.path("value").asText().isBlank();
      default -> false;
    };
  }

  /**
   * 检查作答时长节点的类型及可用值，返回规范化时长信息。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static JsonNode duration(JsonNode value) { // 检查作答时长节点的类型及可用值，返回规范化时长信息。
    return value.isIntegralNumber() && value.canConvertToInt()
        && value.asInt() >= 0 && value.asInt() <= MAX_DURATION_MS ? value : null;
  }

  /**
   * 将题目知识点、版本等训练证据字段复制到目标作答记录。
   *
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @param question 题目数据或评分快照
   */
  public void copyQuestionMetadata(ObjectNode target, JsonNode question) { // 将题目知识点、版本等训练证据字段复制到目标作答记录。
    for (String field : FIELDS) target.set(field, question.get(field));
    if (!target.hasNonNull("difficultyGrade"))
      target.set("difficultyGrade", CatalogService.difficultyGrade(question.path("difficulty").asText()));
  }

  /**
   * 建立题目快照解析上下文，供批量作答元数据补全复用。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 处理得到的 {@code Snapshots} 对象，供调用链后续步骤使用
   */
  public Snapshots snapshots(String user) { // 建立题目快照解析上下文，供批量作答元数据补全复用。
    return new Snapshots(user);
  }

  /**
   * 作答元数据补全使用的题目快照解析上下文。
   */
  public final class Snapshots {
    private final String user;
    private final Map<String, JsonNode> sessions = new HashMap<>();
    private final Map<String, JsonNode> versions = new HashMap<>();

    /**
     * 创建Snapshots实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
     *
     * @param user 当前用户或记录所属用户的 ID
     */
    private Snapshots(String user) { // 限制工具类实例化。
      this.user = user;
    }

    /**
     * 按题目标识或版本查找对应快照，避免训练证据误关联到新版本题目。
     *
     * @param attempt 用户作答记录
     * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
     */
    public JsonNode resolve(ObjectNode attempt) { // 按题目标识或版本查找对应快照，避免训练证据误关联到新版本题目。
      if (attempt.hasNonNull("knowledgeId") && attempt.hasNonNull("subjectId")) return attempt;
      String version = attempt.path("questionVersionId").asText();
      JsonNode session = sessions.computeIfAbsent(attempt.path("sessionId").asText(),
          id -> db.find("practice_sessions", id, user).<JsonNode>map(n -> n).orElse(obj()));
      for (JsonNode question : session.path("questions"))
        if (question.path("versionId").asText().equals(version)) return question;
      return versions.computeIfAbsent(version, id -> db.find("questions", id, "public")
          .map(n -> n.path("question")).orElseGet(() -> obj()));
    }
  }
}
