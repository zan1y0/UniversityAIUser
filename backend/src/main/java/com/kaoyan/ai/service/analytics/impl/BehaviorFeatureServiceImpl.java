/**
 * 文件说明：行为特征查询服务，读取特征快照、标签、指标与脱敏时间线，并执行本人/管理员权限校验。
 */
package com.kaoyan.ai.service.analytics.impl;

import com.kaoyan.ai.service.analytics.BehaviorFeatureService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 行为特征查询服务：只读特征表与原始事件，不做实时计算。
 * <p>权限：本人可查自己，管理员可查全部；教师查他人需班级授权，当前版本尚未接入，统一拒绝。</p>
 */
@Service("behaviorFeatureService")
public class BehaviorFeatureServiceImpl implements BehaviorFeatureService {
  private static final Set<String> WINDOWS = Set.of("realtime", "7d");

  private final RecordRepository db;

  public BehaviorFeatureServiceImpl(RecordRepository db) { // 初始化BehaviorFeatureService，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 查询单个用户的特征快照。
   *
   * @param viewer 当前登录用户
   * @param role 当前角色
   * @param target 目标用户，me 表示本人
   * @param window 窗口 realtime 或 7d
   * @return 特征快照
   */
  public ObjectNode feature(String viewer, String role, String target, String window) { // 查询单个用户的特征快照。
    String uid = resolve(viewer, target);
    allow(viewer, role, uid);
    return snapshot(uid, window);
  }

  /**
   * 查询画像标签。
   *
   * @param viewer 当前登录用户
   * @param role 当前角色
   * @param target 目标用户
   * @param minConfidence 置信度下限
   * @return 标签结果
   */
  public ObjectNode tags(String viewer, String role, String target, double minConfidence) { // 查询画像标签。
    ObjectNode feature = feature(viewer, role, target, "7d");
    ArrayNode filtered = arr();
    for (JsonNode tag : feature.path("tags"))
      if (tag.path("confidence").asDouble(0) >= minConfidence) filtered.add(tag);
    ObjectNode data = obj();
    data.put("userId", feature.path("userId").asText());
    data.put("dataSource", "USER_BEHAVIOR_TRACKING");
    data.set("tags", filtered);
    return data;
  }

  /**
   * 查询数值指标。
   *
   * @param viewer 当前登录用户
   * @param role 当前角色
   * @param target 目标用户
   * @return 指标结果
   */
  public ObjectNode metrics(String viewer, String role, String target) { // 查询数值指标。
    ObjectNode feature = feature(viewer, role, target, "realtime");
    ObjectNode data = obj();
    data.put("userId", feature.path("userId").asText());
    data.put("computedAt", feature.path("computedAt").asText());
    data.put("dataSource", "USER_BEHAVIOR_TRACKING");
    data.set("metrics", feature.path("metrics"));
    return data;
  }

  /**
   * 批量查询特征。
   *
   * @param viewer 当前登录用户
   * @param role 当前角色
   * @param body 包含 userIds 与 window
   * @return 批量结果
   */
  public ObjectNode batch(String viewer, String role, JsonNode body) { // 批量查询特征。
    JsonNode ids = body == null ? null : body.path("userIds");
    if (ids == null || !ids.isArray() || ids.isEmpty())
      throw new ApiException(400, "INVALID_REQUEST", "userIds 不能为空");
    if (ids.size() > 100) throw new ApiException(400, "INVALID_REQUEST", "一次最多查询 100 人");
    String window = body.path("window").asText("realtime");

    ArrayNode items = arr();
    ArrayNode missing = arr();
    Set<String> seen = new HashSet<>();
    for (JsonNode node : ids) {
      String id = node.asText("");
      if (id.isBlank() || !seen.add(id))
        throw new ApiException(400, "INVALID_REQUEST", "userIds 含空值或重复项");
      if (!"ADMIN".equals(role) && !viewer.equals(id))
        throw new ApiException(403, "FORBIDDEN", "当前角色不能批量查看他人特征");
      Optional<ObjectNode> found = db.find("behavior_features", id + ":" + normalize(window), id);
      if (found.isPresent()) items.add(found.get());
      else missing.add(id);
    }

    ObjectNode data = obj();
    data.put("dataSource", "USER_BEHAVIOR_TRACKING");
    data.set("items", items);
    data.set("missing", missing);
    return data;
  }

  /**
   * 查询脱敏行为时间线。
   *
   * @param viewer 当前登录用户
   * @param role 当前角色
   * @param target 目标用户
   * @param limit 条数
   * @param before 游标时间
   * @return 时间线
   */
  public ObjectNode timeline(String viewer, String role, String target, int limit, String before) { // 查询脱敏行为时间线。
    String uid = resolve(viewer, target);
    if (!viewer.equals(uid) && !"ADMIN".equals(role))
      throw new ApiException(403, "FORBIDDEN", "只能查看本人的行为时间线");
    int size = Math.max(1, Math.min(200, limit));
    Instant cursor = parseInstant(before);

    List<ObjectNode> events = new ArrayList<>(db.list("behavior_events", uid));
    events.sort(
        (a, b) -> {
          Instant x = parseInstant(a.path("occurredAt").asText(""));
          Instant y = parseInstant(b.path("occurredAt").asText(""));
          if (x == null && y == null) return 0;
          if (x == null) return 1;
          if (y == null) return -1;
          return y.compareTo(x);
        });

    ArrayNode items = arr();
    Instant next = null;
    for (ObjectNode event : events) {
      Instant at = parseInstant(event.path("occurredAt").asText(""));
      if (at == null) continue;
      if (cursor != null && !at.isBefore(cursor)) continue;
      if (items.size() >= size) {
        next = at;
        break;
      }
      ObjectNode item = obj();
      item.put("eventId", event.path("eventId").asText());
      item.put("name", event.path("name").asText());
      item.put("occurredAt", at.toString());
      item.put("page", event.path("page").asText());
      if (event.path("module").isTextual()) item.put("module", event.path("module").asText());
      item.put("summary", summary(event));
      items.add(item);
    }

    ObjectNode data = obj();
    data.put("userId", uid);
    data.put("dataSource", "USER_BEHAVIOR_TRACKING");
    data.set("items", items);
    if (next == null) data.putNull("nextBefore");
    else data.put("nextBefore", next.toString());
    return data;
  }

  /**
   * 计算特征新鲜度秒数。
   *
   * @param feature 特征快照
   * @return 距计算时间的秒数
   */
  public long freshness(ObjectNode feature) { // 计算特征新鲜度秒数。
    Instant at = parseInstant(feature.path("computedAt").asText(""));
    return at == null ? 0 : Math.max(0, Duration.between(at, Instant.now()).getSeconds());
  }

  private ObjectNode snapshot(String uid, String window) { // 查询指定用户和时间窗口的行为特征快照。
    String normalized = normalize(window);
    return db
        .find("behavior_features", uid + ":" + normalized, uid)
        .orElseThrow(() -> new ApiException(404, "FEATURE_NOT_READY", "该用户暂无行为特征数据"));
  }

  private String resolve(String viewer, String target) { // 将当前用户别名或空目标解析为实际用户标识。
    if (target == null || target.isBlank() || "me".equals(target)) return viewer;
    return target;
  }

  private void allow(String viewer, String role, String uid) { // 校验查看权限，仅允许本人或管理员访问行为特征。
    if (viewer.equals(uid)) return;
    if ("ADMIN".equals(role)) return;
    throw new ApiException(403, "FORBIDDEN", "只能查看本人的行为特征");
  }

  private String normalize(String window) { // 将不支持的行为统计窗口归一为实时窗口。
    return WINDOWS.contains(window) ? window : "realtime";
  }

  private String summary(ObjectNode event) { // 将行为事件转换为便于阅读的中文摘要。
    String name = event.path("name").asText("");
    JsonNode props = event.path("props");
    return switch (name) {
      case "page_view" -> "打开页面 " + event.path("page").asText("");
      case "page_leave" -> "停留 " + Math.round(props.path("dwellMs").asLong(0) / 1000.0) + " 秒";
      case "answer_submit" -> "提交答案（" + (props.path("correct").asBoolean(false) ? "正确" : "错误")
          + "），用时 " + Math.round(props.path("elapsedMs").asLong(0) / 1000.0) + " 秒";
      case "qa_ask" -> "发起答疑，结果 " + props.path("result").asText("未知");
      case "practice_start" -> "开始练习，" + props.path("questionCount").asInt(0) + " 题";
      case "exam_session" -> "模考阶段 " + props.path("phase").asText("");
      case "plan_generate" -> "生成学习计划，" + props.path("taskCount").asInt(0) + " 个任务";
      case "plan_confirm" -> "确认学习计划";
      case "task_complete" -> "完成计划任务";
      case "school_search" -> "查询院校，" + props.path("resultCount").asInt(0) + " 条结果";
      case "school_compare" -> "对比院校 " + props.path("count").asInt(0) + " 所";
      case "api_error" -> "接口失败 " + props.path("op").asText("") + "（" + props.path("httpStatus").asInt(0) + "）";
      case "empty_state" -> "空状态 " + props.path("scene").asText("");
      case "wrong_review" -> "查看错题";
      case "recognition_done" -> "拍照识题完成";
      default -> "触发 " + name;
    };
  }

  private Instant parseInstant(String value) { // 解析行为事件的时间字符串。
    try {
      return value == null || value.isBlank() ? null : Instant.parse(value);
    } catch (Exception error) {
      return null;
    }
  }
}
