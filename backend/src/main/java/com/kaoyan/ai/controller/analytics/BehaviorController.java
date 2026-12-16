/**
 * 文件说明：用户行为采集与实时特征的 HTTP 入口，负责身份解析、参数绑定与统一响应封装。
 */
package com.kaoyan.ai.controller.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.analytics.BehaviorFeatureService;
import com.kaoyan.ai.service.analytics.BehaviorIngestService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 用户行为采集与实时特征接口。
 * <p>写接口：{@code POST /api/v1/analytics/behavior-events}。</p>
 * <p>读接口：特征、标签、批量、指标、时间线五项，响应统一标注数据来源为用户行为埋点采集。</p>
 */
@RestController
public class BehaviorController {
  private static final String DATA_ORIGIN = "user-behavior-tracking";

  private final SessionService sessions;
  private final BehaviorIngestService ingest;
  private final BehaviorFeatureService features;

  public BehaviorController(
      SessionService sessions, BehaviorIngestService ingest, BehaviorFeatureService features) { // 初始化BehaviorController，保存依赖或初始数据。
    this.sessions = sessions;
    this.ingest = ingest;
    this.features = features;
  }

  /**
   * 批量上报行为事件，写入消息队列或直接落库。
   *
   * @param body 事件批次
   * @param request 当前请求
   * @return 202 处理回执
   */
  @PostMapping("/api/v1/analytics/behavior-events")
  public ResponseEntity<?> ingest(
      @RequestBody(required = false) JsonNode body, HttpServletRequest request) { // 批量上报行为事件，写入消息队列或直接落库。
    String user = sessions.user(request);
    return ResponseEntity.status(202).body(envelope(request, ingest.ingest(user, body)));
  }

  /**
   * 查询单个用户特征快照。
   *
   * @param userId 用户 ID 或 me
   * @param window realtime 或 7d
   * @param request 当前请求
   * @return 特征快照
   */
  @GetMapping("/api/v1/analytics/behavior/features/{userId}")
  public ResponseEntity<?> feature(
      @PathVariable String userId,
      @RequestParam(defaultValue = "realtime") String window,
      HttpServletRequest request) { // 查询单个用户特征快照。
    ObjectNode data =
        features.feature(sessions.user(request), sessions.role(request), userId, window);
    return withFreshness(request, data, features.freshness(data));
  }

  /**
   * 查询画像标签。
   *
   * @param userId 用户 ID 或 me
   * @param minConfidence 置信度下限
   * @param request 当前请求
   * @return 标签
   */
  @GetMapping("/api/v1/analytics/behavior/features/{userId}/tags")
  public ResponseEntity<?> tags(
      @PathVariable String userId,
      @RequestParam(defaultValue = "0.6") double minConfidence,
      HttpServletRequest request) { // 查询画像标签。
    ObjectNode data =
        features.tags(sessions.user(request), sessions.role(request), userId, minConfidence);
    return ResponseEntity.ok()
        .header("X-Data-Origin", DATA_ORIGIN)
        .body(envelope(request, data));
  }

  /**
   * 批量查询特征。
   *
   * @param body 包含 userIds 与 window
   * @param request 当前请求
   * @return 批量结果
   */
  @PostMapping("/api/v1/analytics/behavior/features/query")
  public ResponseEntity<?> batch(
      @RequestBody(required = false) JsonNode body, HttpServletRequest request) { // 批量查询特征。
    ObjectNode data =
        features.batch(sessions.user(request), sessions.role(request), body);
    return ResponseEntity.ok()
        .header("X-Data-Origin", DATA_ORIGIN)
        .body(envelope(request, data));
  }

  /**
   * 查询数值指标。
   *
   * @param userId 用户 ID 或 me
   * @param request 当前请求
   * @return 指标
   */
  @GetMapping("/api/v1/analytics/behavior/metrics/{userId}")
  public ResponseEntity<?> metrics(
      @PathVariable String userId, HttpServletRequest request) { // 查询数值指标。
    ObjectNode data =
        features.metrics(sessions.user(request), sessions.role(request), userId);
    return withFreshness(request, data, features.freshness(data));
  }

  /**
   * 查询脱敏行为时间线。
   *
   * @param userId 用户 ID 或 me
   * @param limit 条数
   * @param before 游标时间
   * @param request 当前请求
   * @return 时间线
   */
  @GetMapping("/api/v1/analytics/behavior/timeline/{userId}")
  public ResponseEntity<?> timeline(
      @PathVariable String userId,
      @RequestParam(defaultValue = "50") int limit,
      @RequestParam(required = false) String before,
      HttpServletRequest request) { // 查询脱敏行为时间线。
    ObjectNode data =
        features.timeline(
            sessions.user(request), sessions.role(request), userId, limit, before);
    return ResponseEntity.ok()
        .header("X-Data-Origin", DATA_ORIGIN)
        .body(envelope(request, data));
  }

  private ResponseEntity<?> withFreshness(
      HttpServletRequest request, ObjectNode data, long freshness) { // 为行为分析结果附加数据新鲜度信息。
    return ResponseEntity.ok()
        .header("X-Data-Origin", DATA_ORIGIN)
        .header("X-Feature-Freshness", String.valueOf(freshness))
        .body(envelope(request, data));
  }

  private ObjectNode envelope(HttpServletRequest request, JsonNode data) { // 将业务数据封装为包含追踪标识的统一响应。
    return obj(
        "code",
        "OK",
        "message",
        "操作成功",
        "traceId",
        request.getAttribute("traceId"),
        "data",
        data);
  }
}
