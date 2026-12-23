/**
 * 文件说明：学习统计业务服务，汇总学习事件、计划与考试等数据，生成统计和掌握度相关响应。
 */
package com.kaoyan.ai.service.analytics.impl;

import com.kaoyan.ai.service.analytics.AnalyticsService;
import com.kaoyan.ai.service.analytics.KnowledgeTracingService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.manager.practice.AttemptMetadataManager;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 学习统计业务服务，汇总学习事件、计划与考试等数据，生成统计和掌握度相关响应。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}；{@code AttemptMetadataManager metadata}；{@code KnowledgeTracingService knowledgeTracing}。</p>
 */
@Service("analyticsService")
public class AnalyticsServiceImpl implements AnalyticsService {
  private final RecordRepository db;
  private final CatalogService catalog;
  private final AttemptMetadataManager metadata;
  private final KnowledgeTracingService knowledgeTracing;

  /**
   * 创建AnalyticsService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   * @param metadata 作答、文件或任务元数据
   * @param knowledgeTracing 知识追踪和推荐业务服务
   */
  public AnalyticsServiceImpl(RecordRepository db, CatalogService catalog, AttemptMetadataManager metadata,
      KnowledgeTracingService knowledgeTracing) { // 初始化AnalyticsService，保存依赖或初始数据。
    this.db = db;
    this.catalog = catalog;
    this.metadata = metadata;
    this.knowledgeTracing = knowledgeTracing;
  }

  /**
   * 读取用户学习事件，并按统计日期范围筛选。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private List<ObjectNode> events(String user) { // 读取用户学习事件，并按统计日期范围筛选。
    return db.list("study_events", user);
  }

  /**
   * 把学习时间记录整理为可用于统计的时间区间。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private List<long[]> intervals(String user, Instant from, Instant to) { // 把学习时间记录整理为可用于统计的时间区间。
    List<long[]> in = new ArrayList<>();
    for (ObjectNode s : events(user)) {
      JsonNode e = s.path("event");
      long
          a =
              Math.max(
                  from.toEpochMilli(), Instant.parse(e.path("startAt").asText()).toEpochMilli()),
          b = Math.min(to.toEpochMilli(), Instant.parse(e.path("endAt").asText()).toEpochMilli());
      if (a < b) in.add(new long[] {a, b});
    }
    in.sort(Comparator.comparingLong(x -> x[0]));
    List<long[]> merged = new ArrayList<>();
    for (long[] item : in) {
      if (merged.isEmpty() || item[0] > merged.get(merged.size() - 1)[1]) merged.add(item.clone());
      else merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], item[1]);
    }
    return merged;
  }

  /**
   * 根据有效时间区间计算学习分钟数，避免重复累计重叠时间。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private double minutes(String user, LocalDate from, LocalDate to) { // 根据有效时间区间计算学习分钟数，避免重复累计重叠时间。
    return intervals(
            user,
            from.atStartOfDay(ZONE).toInstant(),
            to.plusDays(1).atStartOfDay(ZONE).toInstant())
        .stream()
        .mapToDouble(x -> (x[1] - x[0]) / 60000.0)
        .sum();
  }

  /**
   * 读取统计范围内的有效作答记录，供正确率和学习分析使用。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   * @param subject 学习科目标识
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private List<ObjectNode> attempts(String user, LocalDate from, LocalDate to, String subject) { // 读取统计范围内的有效作答记录，供正确率和学习分析使用。
    var snapshots = metadata.snapshots(user);
    return db.list("attempts", user).stream()
        .filter(
            a -> {
              LocalDate d = Instant.parse(a.path("createdAt").asText()).atZone(ZONE).toLocalDate();
              return !d.isBefore(from)
                  && !d.isAfter(to)
                  && (subject == null
                      || subject.isEmpty()
                      || snapshots.resolve(a).path("subjectId").asText().equals(subject));
            })
        .toList();
  }

  /**
   * 根据有效计数计算比例，处理没有样本的边界情况。
   *
   * @param list 待处理的结果列表
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private Double rate(List<ObjectNode> list) { // 根据有效计数计算比例，处理没有样本的边界情况。
    return list.isEmpty()
        ? null
        : (double) list.stream().filter(x -> x.path("correct").asBoolean()).count() / list.size();
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   * <p>业务拒绝：IDEMPOTENCY_MISMATCH：学习事件内容已变化。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    String user = c.user();
    return switch (op) {
      case "op071" -> {
        JsonNode e = c.body();
        Instant start = Instant.parse(c.b("startAt")), end = Instant.parse(c.b("endAt"));
        require(
            end.isAfter(start)
                && !end.isAfter(Instant.now().plusSeconds(60))
                && Duration.between(start, end).toSeconds() <= 86400,
            "学习事件须为已发生的正时长，单次不超过24小时");
        if (!e.path("taskId").isNull()) {
          boolean found = false;
          for (ObjectNode p : db.list("plans", user))
            for (JsonNode t : p.path("tasks"))
              if (t.path("id").asText().equals(c.b("taskId"))) found = true;
          require(found, "任务不属于当前用户");
        }
        String key = c.b("eventId");
        var existing = db.find("study_events", key, user);
        if (existing.isPresent()) {
          if (!existing.get().path("event").equals(e))
            throw new ApiException(409, "IDEMPOTENCY_MISMATCH", "学习事件内容已变化");
          yield existing.get();
        }
        long overlap = 0;
        for (long[] x : intervals(user, start, end)) overlap += x[1] - x[0];
        ObjectNode saved =
            obj(
                "id",
                id(),
                "event",
                e,
                "effectiveMinutes",
                Math.max(0, (Duration.between(start, end).toMillis() - overlap) / 60000.0),
                "createdAt",
                now());
        db.create("study_events", key, user, saved);
        yield saved;
      }
      case "op072" -> {
        LocalDate from = LocalDate.parse(c.q("from")), to = LocalDate.parse(c.q("to"));
        validateRange(from, to);
        String subject = c.query().has("subjectId") ? c.q("subjectId") : null;
        if (subject != null) catalog.subject(subject);
        var all = attempts(user, from, to, subject);
        ArrayNode curve = arr();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
          var one = attempts(user, d, d, subject);
          curve.add(
              obj(
                  "date",
                  d.toString(),
                  "studyMinutes",
                  minutes(user, d, d),
                  "correctRate",
                  rate(one),
                  "attemptCount",
                  one.size()));
        }
        double numerator = 0, denominator = 0;
        for (ObjectNode s : events(user)) {
          JsonNode e = s.path("event");
          if (!e.path("focusSelfReport").isNull()) {
            Instant lo = from.atStartOfDay(ZONE).toInstant(),
                hi = to.plusDays(1).atStartOfDay(ZONE).toInstant();
            long duration =
                Math.max(
                    0,
                    Math.min(
                            hi.toEpochMilli(),
                            Instant.parse(e.path("endAt").asText()).toEpochMilli())
                        - Math.max(
                            lo.toEpochMilli(),
                            Instant.parse(e.path("startAt").asText()).toEpochMilli()));
            numerator += duration * e.path("focusSelfReport").asDouble();
            denominator += duration;
          }
        }
        yield obj(
            "from",
            from.toString(),
            "to",
            to.toString(),
            "timezone",
            "Asia/Shanghai",
            "studyMinutes",
            minutes(user, from, to),
            "focus",
            denominator == 0 ? null : numerator / denominator,
            "correctRate",
            rate(all),
            "attemptCount",
            all.size(),
            "curve",
            curve,
            "algorithmVersion",
            "interval-union-self-report-v1");
      }
      case "op073" -> {
        LocalDate from = LocalDate.parse(c.q("from")), to = LocalDate.parse(c.q("to"));
        validateRange(from, to);
        ArrayNode items = arr();
        var list = attempts(user, from, to, c.q("subjectId"));
        var snapshots = metadata.snapshots(user);
        Map<String, List<ObjectNode>> grouped = new HashMap<>();
        for (ObjectNode attempt : list) {
          String knowledge = snapshots.resolve(attempt).path("knowledgeId").asText();
          grouped.computeIfAbsent(knowledge, ignored -> new ArrayList<>()).add(attempt);
        }
        JsonNode tree = catalog.subject(c.q("subjectId"));
        // 章节父节点（如「数学一」「高等数学」）没有可练习的题目，不参与薄弱点排行。
        Set<String> parentIds = new HashSet<>();
        for (JsonNode k : tree.path("nodes")) {
          if (k.hasNonNull("parentId")) parentIds.add(k.path("parentId").asText());
        }
        for (JsonNode k : tree.path("nodes")) {
          if (parentIds.contains(k.path("id").asText())) continue;
          var selected = grouped.getOrDefault(k.path("id").asText(), List.of());
          items.add(
              obj(
                  "knowledgeId",
                  k.get("id"),
                  "name",
                  k.get("name"),
                  "mastery",
                  rate(selected),
                  "sampleCount",
                  selected.size()));
        }
        ObjectNode radar = obj(
            "subjectId",
            c.q("subjectId"),
            "from",
            from.toString(),
            "to",
            to.toString(),
            "items",
            items,
            "algorithmVersion",
            "empirical-correct-rate-v1");
        knowledgeTracing.applyLegacy(user, c.q("subjectId"), from, to, op, radar);
        yield radar;
      }
      case "op074" -> {
        LocalDate start = LocalDate.parse(c.q("weekStart"));
        require(start.getDayOfWeek() == DayOfWeek.MONDAY, "weekStart 必须是周一");
        double min = minutes(user, start, start.plusDays(6));
        var all = attempts(user, start, start.plusDays(6), null);
        yield obj(
            "weekStart",
            start.toString(),
            "timezone",
            "Asia/Shanghai",
            "status",
            "completed",
            "studyMinutes",
            min,
            "correctRate",
            rate(all),
            "summary",
            "本周累计学习 " + Math.round(min) + " 分钟，提交 " + all.size() + " 次练习。",
            "suggestions",
            all.isEmpty() ? arr("完成课程练习后再观察正确率与薄弱点。") : arr("复习错题，并在下周进行同类题训练。"),
            "algorithmVersion",
            "weekly-aggregate-v1",
            "generatedAt",
            now());
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 检查统计起止日期和允许跨度，拒绝不合法的日期范围。
   *
   * @param from 统计或筛选的起始日期
   * @param to 统计或筛选的结束日期
   */
  private void validateRange(LocalDate from, LocalDate to) { // 检查统计起止日期和允许跨度，拒绝不合法的日期范围。
    require(
        !to.isBefore(from) && java.time.temporal.ChronoUnit.DAYS.between(from, to) <= 365,
        "查询日期范围须为1至366天");
  }
}
