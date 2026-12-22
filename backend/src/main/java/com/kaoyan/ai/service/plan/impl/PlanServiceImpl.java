/**
 * 文件说明：学习计划业务服务，根据用户资料和学习目录生成计划，维护任务、计划进度及资源归属。
 */
package com.kaoyan.ai.service.plan.impl;

import com.kaoyan.ai.service.plan.PlanService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.catalog.ProfessionalCategories;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.profile.ProfileService;
import com.kaoyan.ai.service.study.StudyFocusService;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 学习计划业务服务，根据用户资料和学习目录生成计划，维护任务、计划进度及资源归属。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code ProfileService profiles}；{@code CatalogService catalog}；{@code StudyFocusService focus}。</p>
 */
@Service("planService")
public class PlanServiceImpl implements PlanService {
  private final RecordRepository db;
  private final ProfileService profiles;
  private final CatalogService catalog;
  private final StudyFocusService focus;

  /**
   * 创建PlanService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param profiles 用户学习资料服务
   * @param catalog 公共目录查询服务
   * @param focus 专注计时服务
   */
  public PlanServiceImpl(RecordRepository db, ProfileService profiles, CatalogService catalog, StudyFocusService focus) { // 初始化PlanService，保存依赖或初始数据。
    this.db = db;
    this.profiles = profiles;
    this.catalog = catalog;
    this.focus = focus;
  }

  /**
   * 按当前用户读取学习计划，保留资源归属约束。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode get(String user, String id) { // 按当前用户读取学习计划，保留资源归属约束。
    return db.get("plans", id, user);
  }

  /**
   * 结合个人资料、目标和目录生成计划或替换候选，并准备任务进度初始数据。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param replaceId 需要替换的已有学习计划标识
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode generate(DomainContext c, String replaceId) { // 结合个人资料、目标和目录生成计划或替换候选，并准备任务进度初始数据。
    JsonNode b = c.body();
    LocalDate target = LocalDate.parse(c.b("targetDate"));
    require(target.isAfter(today()) && target.isBefore(today().plusYears(3)), "目标日期必须晚于今天且在三年内");
    ObjectNode profile = profiles.get(c.user());
    version(profile, c.integer("profileVersion"));
    int budget = c.integer("dailyMinutes");
    List<String> subjects = new ArrayList<>();
    Map<String, Double> weights = new HashMap<>();
    for (JsonNode x : b.path("baseline")) {
      catalog.subject(x.path("subjectId").asText());
      require(x.path("score").asDouble() <= x.path("maxScore").asDouble(), "基础分数不得超过满分");
      String sid = x.path("subjectId").asText();
      subjects.add(sid);
      weights.put(sid, 1.0 + (1 - x.path("score").asDouble() / x.path("maxScore").asDouble()));
    }
    if (subjects.isEmpty()) {
      String targetProgram = profile.path("targetProgramId").asText("");
      String category = targetProgram.isBlank() ? "" : ProfessionalCategories.classify(catalog.program(targetProgram));
      for (ObjectNode t : catalog.records("knowledge_trees")) {
        boolean shared = t.path("scope").asText().equals("discipline");
        boolean selected = shared ? !category.isBlank() && t.path("discipline").asText().equals(category)
            && ProfessionalCategories.subjectIds(category).contains(t.path("subjectId").asText())
            : t.has("category") && !t.path("category").asText().equals("professional");
        if (selected && !subjects.contains(t.path("subjectId").asText())) {
          subjects.add(t.path("subjectId").asText());
          weights.put(t.path("subjectId").asText(), 1.0);
        }
      }
    }
    require(!subjects.isEmpty(), "没有可用于学习规划的课程资料");
    ArrayNode tasks = arr();
    List<ObjectNode> retained = new ArrayList<>();
    Set<LocalDate> retainedDates = new HashSet<>();
    if (replaceId != null)
      for (JsonNode t : get(c.user(), replaceId).path("tasks"))
        if ("completed".equals(t.path("status").asText())) {
          retained.add((ObjectNode) t);
          retainedDates.add(LocalDate.parse(t.path("scheduledDate").asText()));
        }
    int maxDays = (int) java.time.temporal.ChronoUnit.DAYS.between(today(), target);
    double weightSum = weights.values().stream().mapToDouble(Double::doubleValue).sum();
    for (int d = 0; d < maxDays; d++) {
      LocalDate day = today().plusDays(d);
      if (retainedDates.contains(day)) continue;
      int remaining = budget;
      for (int i = 0; i < subjects.size() && remaining > 0; i++) {
        String sid = subjects.get(i);
        int minutes =
            i == subjects.size() - 1
                ? remaining
                : Math.min(
                    remaining,
                    Math.max(1, (int) Math.floor(budget * weights.get(sid) / weightSum)));
        remaining -= minutes;
        JsonNode tree = catalog.subject(sid);
        JsonNode k =
            tree.path("nodes").isEmpty()
                ? null
                : tree.path("nodes").get(d % tree.path("nodes").size());
        tasks.add(
            obj(
                "id",
                id(),
                "subjectId",
                sid,
                "knowledgeId",
                k == null ? null : k.get("id"),
                "scheduledDate",
                day.toString(),
                "minutes",
                minutes,
                "content",
                (d % 7 == 6 ? "周测与错题复盘：" : "知识点复习与练习：")
                    + (k == null ? "课程综合复习" : k.path("name").asText()),
                "status",
                "pending",
                "completedAt",
                null,
                "version",
                1));
      }
    }
    List<ObjectNode> ordered = new ArrayList<>(retained);
    for (JsonNode t : tasks) ordered.add((ObjectNode) t);
    ordered.sort(
        Comparator.comparing((ObjectNode t) -> t.path("scheduledDate").asText())
            .thenComparing(t -> t.path("content").asText()));
    tasks = arr();
    ordered.forEach(tasks::add);

    String pid = id();
    ObjectNode p =
        obj(
            "id",
            pid,
            "status",
            "draft",
            "targetDate",
            target.toString(),
            "dailyMinutes",
            budget,
            "profileVersion",
            profile.get("version"),
            "tasks",
            tasks,
            "view",
            "day",
            "viewDate",
            today().toString(),
            "version",
            1,
            "createdAt",
            now());
    db.create("plans", pid, c.user(), p);
    return obj(
        "kind",
        "plan",
        "plan",
        p,
        "reason",
        replaceId == null ? "按剩余时间、每日预算和基础薄弱程度分配；确认后才生效。" : "基于已完成任务生成调整草稿，确认前原计划继续生效。",
        "sources",
        arr(),
        "modelVersion",
        "rule-planner-v1");
  }

  /**
   * 按指定统计范围汇总计划任务完成情况，生成进度响应。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param plan 当前用户的学习计划
   * @param range 进度或统计范围
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode progress(String user, ObjectNode plan, String range) { // 按指定统计范围汇总计划任务完成情况，生成进度响应。
    int total = 0, complete = 0, count = 0, done = 0;
    LocalDate weekStart = today().with(java.time.DayOfWeek.MONDAY);
    LocalDate start =
        range.equals("week")
            ? weekStart
            : range.equals("month") ? today().withDayOfMonth(1) : LocalDate.of(2000, 1, 1);
    LocalDate end =
        range.equals("week")
            ? weekStart.plusDays(6)
            : range.equals("month") ? today().withDayOfMonth(1).plusMonths(1).minusDays(1) : LocalDate.of(9999, 12, 31);
    for (JsonNode t : plan.path("tasks")) {
      LocalDate date = LocalDate.parse(t.path("scheduledDate").asText());
      if (!date.isBefore(start) && !date.isAfter(end)) {
        total += t.path("minutes").asInt();
        count++;
        if (t.path("status").asText().equals("completed")) {
          complete += t.path("minutes").asInt();
          done++;
        }
      }
    }
    return obj(
        "planId",
        plan.get("id"),
        "timeRange",
        range,
        "plannedMinutes",
        total,
        "completedMinutes",
        complete,
        "plannedTasks",
        count,
        "completedTasks",
        done,
        "completionRate",
        count == 0 ? null : (double) done / count,
        "version",
        plan.get("version"));
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   * <p>业务拒绝：PLAN_NOT_DRAFT：仅草稿计划可以直接修改任务；PLAN_NOT_DRAFT：计划已确认或已被替换。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    String uid = c.user(), pid = c.path("id");
    ObjectNode p = get(uid, pid);
    int pv = p.path("version").asInt();
    return switch (op) {
      case "op051" -> {
        ObjectNode result = p.deepCopy();
        String view = c.q("view");
        LocalDate date = LocalDate.parse(c.q("date"));
        LocalDate from =
            view.equals("week")
                ? date.with(java.time.DayOfWeek.MONDAY)
                : view.equals("month") ? date.withDayOfMonth(1) : date;
        LocalDate to =
            view.equals("week")
                ? from.plusDays(6)
                : view.equals("month") ? from.plusMonths(1).minusDays(1) : date;
        ArrayNode tasks = arr();
        for (JsonNode t : p.path("tasks")) {
          LocalDate d = LocalDate.parse(t.path("scheduledDate").asText());
          if (!d.isBefore(from) && !d.isAfter(to)) tasks.add(t);
        }
        result.set("tasks", tasks);
        result.put("view", view);
        result.put("viewDate", date.toString());
        yield result;
      }
      case "op052", "op055" -> {
        ObjectNode task = null;
        for (JsonNode t : p.path("tasks"))
          if (t.path("id").asText().equals(c.path("taskId"))) task = (ObjectNode) t;
        if (task == null) throw ApiException.missing();
        version(task, c.integer("version"));
        int tv = task.path("version").asInt();
        if (op.equals("op052")) {
          if (!p.path("status").asText().equals("draft"))
            throw new ApiException(409, "PLAN_NOT_DRAFT", "仅草稿计划可以直接修改任务");
          for (String k : List.of("scheduledDate", "minutes", "content"))
            if (c.body().has(k)) task.set(k, c.body().get(k));
          require(
              !LocalDate.parse(task.path("scheduledDate").asText())
                  .isAfter(LocalDate.parse(p.path("targetDate").asText())),
              "任务日期不能晚于目标日期");
          int dayMinutes = 0;
          for (JsonNode t : p.path("tasks"))
            if (t.path("scheduledDate").asText().equals(task.path("scheduledDate").asText()))
              dayMinutes += t.path("minutes").asInt();
          int dayLimit = p.path("dailyMinutes").asInt(1440);
          require(dayMinutes <= dayLimit, "单日计划超过计划每日时长");
        } else {
          if (!p.path("status").asText().equals("active")) throw ApiException.state("仅生效计划可完成任务");
          if (task.path("status").asText().equals("completed")) throw ApiException.state("任务已完成");
          focus.finishForCompletion(uid, task.path("id").asText(), Instant.now());
          task.put("status", "completed");
          task.put("completedAt", now());
        }
        task.put("version", tv + 1);
        p.put("version", pv + 1);
        db.update("plans", pid, uid, p, pv);
        yield task;
      }
      case "op053" -> {
        version(p, c.integer("version"));
        if (!p.path("status").asText().equals("draft"))
          throw new ApiException(409, "PLAN_NOT_DRAFT", "计划已确认或已被替换");
        ObjectNode profile = profiles.get(uid);
        int oldProfile = profile.path("version").asInt();
        version(profile, p.path("profileVersion").asInt());
        String active = profile.path("activePlanId").asText();
        if (!active.isEmpty() && !profile.path("activePlanId").isNull()) {
          ObjectNode previous = get(uid, active);
          int v = previous.path("version").asInt();
          previous.put("status", "superseded");
          previous.put("version", v + 1);
          db.update("plans", active, uid, previous, v);
        }
        p.put("status", "active");
        p.put("version", pv + 1);
        db.update("plans", pid, uid, p, pv);
        profile.put("activePlanId", pid);
        profile.put("version", oldProfile + 1);
        db.update("profiles", uid, uid, profile, oldProfile);
        yield p;
      }
      case "op056" -> progress(uid, p, c.q("timeRange"));
      default -> throw new IllegalArgumentException(op);
    };
  }

  /**
   * 根据当前计划和用户输入构造调整所需内容，供计划变更流程使用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode adjustment(DomainContext c) { // 根据当前计划和用户输入构造调整所需内容，供计划变更流程使用。
    ObjectNode p = get(c.user(), c.path("id"));
    require(p.path("status").asText().equals("active"), "只能调整生效计划");
    version(p, c.integer("progressVersion"));
    ObjectNode profile = profiles.get(c.user());
    LocalDate target = LocalDate.parse(p.path("targetDate").asText());
    // 原计划的目标日期可能已经过期，调整时顺延为未来 60 天，避免生成调整草稿时校验失败。
    if (!target.isAfter(today()) || !target.isBefore(today().plusYears(3))) {
      target = today().plusDays(60);
    }
    JsonNode input =
        obj(
            "profileVersion",
            profile.get("version"),
            "targetDate",
            target.toString(),
            "dailyMinutes",
            c.integer("timeBudget"),
            "baseline",
            profile.get("baseline"));
    return generate(new DomainContext(c.user(), c.paths(), c.query(), input), c.path("id"));
  }
}
