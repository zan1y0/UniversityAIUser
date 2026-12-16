/**
 * 文件说明：学习督促业务服务，维护用户模式和任务督促状态，处理开始、稍后提醒、完成等动作及定时检查。
 */
package com.kaoyan.ai.service.study.impl;

import com.kaoyan.ai.service.study.StudySupervisionService;
import com.kaoyan.ai.service.study.StudyFocusService;

import com.kaoyan.ai.model.study.bo.StudyMode;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.profile.AvatarService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.plan.PlanService;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 学习督促业务服务，维护用户模式和任务督促状态，处理开始、稍后提醒、完成等动作及定时检查。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code EventService events}；{@code PlanService plans}；{@code StudyFocusService focus}；{@code AvatarService avatars}。</p>
 */
@Service("studySupervisionService")
public class StudySupervisionServiceImpl implements StudySupervisionService {
  private static final String TABLE = "study_supervision";
  private static final String TASK = "task:";
  private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("MM-dd HH:mm");
  private final RecordRepository db;
  private final EventService events;
  private final PlanService plans;
  private final StudyFocusService focus;
  private final AvatarService avatars;

  /**
   * 创建StudySupervisionService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param events 持久化事件发布和 SSE 推送服务
   * @param plans 学习计划服务
   * @param focus 专注计时服务
   * @param avatars 导学助手设置服务
   */
  public StudySupervisionServiceImpl(RecordRepository db, EventService events, PlanService plans, StudyFocusService focus,
      AvatarService avatars) { // 初始化StudySupervisionService，保存依赖或初始数据。
    this.db = db;
    this.events = events;
    this.plans = plans;
    this.focus = focus;
    this.avatars = avatars;
  }

  /**
   * 读取用户保存的助手学习模式并转换为督促策略枚举。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 处理得到的 {@code StudyMode} 对象，供调用链后续步骤使用
   */
  private StudyMode mode(String user) { // 读取用户保存的助手学习模式并转换为督促策略枚举。
    return StudyMode.parse(avatars.studyMode(user).toUpperCase(Locale.ROOT));
  }

  /**
   * 返回当前用户的学习模式设置。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode settings(String user) { // 返回当前用户的学习模式设置。
    return obj("mode", mode(user).name());
  }

  /**
   * 校验模式值并锁定用户，持久化选择后返回生效的模式。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public ObjectNode saveMode(String user, String value) { // 校验模式值并锁定用户，持久化选择后返回生效的模式。
    StudyMode selected = StudyMode.parse(value);
    db.lockOwner(user);
    avatars.saveStudyMode(user, selected.name().toLowerCase(Locale.ROOT));
    return obj("mode", selected.name());
  }

  /**
   * 保存用户任务督促元数据，读取并递增版本以协调并发更新。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param row 从数据库或输入读取的记录
   */
  private void store(String user, String id, ObjectNode row) { // 保存用户任务督促元数据，读取并递增版本以协调并发更新。
    int version = row.path("version").asInt(0);
    if (version == 0) version = db.find(TABLE, id, user).map(n -> n.path("version").asInt()).orElse(0);
    row.put("version", version + 1);
    if (version == 0) db.create(TABLE, id, user, row);
    else db.update(TABLE, id, user, row, version);
  }

  /**
   * 读取用户资料关联的有效学习计划，无有效计划时返回空任务结构。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode plan(String user) { // 读取用户资料关联的有效学习计划，无有效计划时返回空任务结构。
    return db.find("profiles", user, user)
        .flatMap(p -> db.find("plans", p.path("activePlanId").asText(), user))
        .filter(p -> p.path("status").asText().equals("active")).orElseGet(() -> obj("tasks", arr()));
  }

  /**
   * 把计划中的任务数组转换为列表，供状态汇总和提醒筛选使用。
   *
   * @param plan 当前用户的学习计划
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private List<JsonNode> tasks(ObjectNode plan) { // 把计划中的任务数组转换为列表，供状态汇总和提醒筛选使用。
    return StreamSupport.stream(plan.path("tasks").spliterator(), false).toList();
  }

  /**
   * 读取用户的任务督促元数据，并按任务标识建立索引。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private Map<String, ObjectNode> metadata(String user) { // 读取用户的任务督促元数据，并按任务标识建立索引。
    return db.list(TABLE, user).stream().filter(n -> n.path("key").asText().startsWith(TASK))
        .collect(Collectors.toMap(n -> n.path("key").asText().substring(TASK.length()), Function.identity()));
  }

  /**
   * 创建任务督促初始结构，准备任务键和动作回执集合。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private static ObjectNode emptyTask(String id) { // 创建任务督促初始结构，准备任务键和动作回执集合。
    return obj("key", TASK + id, "receipts", obj());
  }

  /**
   * 判断任务是否处于 pending 或 overdue 等待处理状态。
   *
   * @param task 当前学习或教学任务
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private static boolean pending(JsonNode task) { // 判断任务是否处于 pending 或 overdue 等待处理状态。
    return Set.of("pending", "overdue").contains(task.path("status").asText());
  }

  /**
   * 按字段读取可选时间戳，字段为空时返回 null。
   *
   * @param node 待解析的 JSON 节点或知识点
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 处理得到的 {@code Instant} 对象，供调用链后续步骤使用
   */
  private static Instant instant(JsonNode node, String key) { // 按字段读取可选时间戳，字段为空时返回 null。
    return node.hasNonNull(key) ? Instant.parse(node.path(key).asText()) : null;
  }

  /**
   * 判断任务仍待处理且元数据中尚无开始时间。
   *
   * @param task 当前学习或教学任务
   * @param meta 任务督促元数据
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private static boolean unstarted(JsonNode task, JsonNode meta) { // 判断任务仍待处理且元数据中尚无开始时间。
    return pending(task) && !meta.hasNonNull("startedAt");
  }

  /**
   * 从任务内容字段提取用于提醒展示的标题。
   *
   * @param task 当前学习或教学任务
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String title(JsonNode task) { // 从任务内容字段提取用于提醒展示的标题。
     return task.path("content").asText(); }
  /**
   * 读取计划任务标识，供督促记录、卡片及动作关联。
   *
   * @param task 当前学习或教学任务
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String taskId(JsonNode task) { // 读取计划任务标识，供督促记录、卡片及动作关联。
     return task.path("id").asText(); }
  /**
   * 将时间点转换为业务时区的展示时间。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String display(Instant value) { // 将时间点转换为业务时区的展示时间。
     return DISPLAY.format(value.atZone(ZONE)); }

  /**
   * 根据任务类型生成可立即开始的具体学习步骤提示。
   *
   * @param task 当前学习或教学任务
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String step(JsonNode task) { // 根据任务类型生成可立即开始的具体学习步骤提示。
    String text = title(task);
    if (text.contains("长难句")) return "先读一句，找出主谓宾";
    if (text.contains("错题") || text.contains("练习")) return "先读一道题，圈出已知条件";
    if (text.contains("单词") || text.contains("词汇")) return "先挑一个单词，读一遍并回忆词义";
    return "先打开这项任务的材料，读第一小段并圈出一个关键词";
  }

  /**
   * 从有效未开始任务中结合优先级和时长选取提醒目标，缺少必要数据时保留原任务。
   *
   * @param original 原始导入证据或修改前数据
   * @param tasks 学习计划任务列表
   * @param meta 任务督促元数据
   * @param now 本次处理采用的当前时刻
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode recommend(JsonNode original, List<JsonNode> tasks, Map<String, ObjectNode> meta, Instant now) { // 从有效未开始任务中结合优先级和时长选取提醒目标，缺少必要数据时保留原任务。
    if (!original.path("priority").isIntegralNumber() || original.path("minutes").asInt() <= 0) return original;
    return tasks.stream().filter(t -> t.path("priority").isIntegralNumber() && t.path("minutes").asInt() > 0)
        .filter(t -> {
          var data = meta.getOrDefault(taskId(t), emptyTask(taskId(t)));
          Instant schedule = instant(data, "scheduledAt");
          return unstarted(t, data) && (schedule != null ? !schedule.isAfter(now)
              : t.path("scheduledDate").asText().compareTo(now.atZone(ZONE).toLocalDate().toString()) <= 0);
        })
        .max(Comparator.comparingInt(t -> t.path("priority").asInt())).orElse(original);
  }

  /**
   * 组合模式、原任务、建议任务和提醒轮次，生成前端展示的督促卡片。
   *
   * @param mode 学习模式或处理模式
   * @param source 请求来源、数据来源或推理来源标识
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @param schedule 任务计划时间
   * @param round 当前提醒轮次
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode card(StudyMode mode, JsonNode source, JsonNode target, Instant schedule, int round) { // 组合模式、原任务、建议任务和提醒轮次，生成前端展示的督促卡片。
    return obj("taskId", taskId(target), "sourceTaskId", taskId(source), "title", title(target),
        "scheduledAt", schedule.toString(), "scheduledLabel", display(schedule), "round", round,
        "action", mode.action, "text", mode.reminder(title(target), display(schedule), step(target)),
        "priority", target.path("priority").isIntegralNumber() ? target.get("priority") : null,
        "minutes", target.path("minutes").asInt() > 0 ? target.path("minutes").asInt() : null);
  }

  // Called with the same owner lock as plan writes and mode changes.
  /**
   * 扫描有效计划的任务及督促元数据，按模式和时间推进提醒状态，跳过已完成或不适用任务。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param plan 当前用户的学习计划
   * @param now 本次处理采用的当前时刻
   */
  public void scan(String user, ObjectNode plan, Instant now) { // 扫描有效计划的任务及督促元数据，按模式和时间推进提醒状态，跳过已完成或不适用任务。
    if (!plan.path("status").asText().equals("active")) return;
    StudyMode selected = mode(user);
    var meta = metadata(user);
    if (meta.isEmpty()) return;
    var tasks = tasks(plan);
    for (JsonNode task : tasks) {
      String id = taskId(task);
      var info = meta.get(id);
      if (info == null || !unstarted(task, info)) continue;
      Instant start = instant(info, "scheduledAt");
      if (start == null) continue;
      ObjectNode receipt = info.withObject("/receipts").withObjectProperty(start.toString());
      int round = selected.round(start, now, instant(receipt, "first"), receipt.has("second"));
      if (round == 0) continue;
      var target = selected == StudyMode.SCHOLAR ? recommend(task, tasks, meta, now) : task;
      var card = card(selected, task, target, start, round);
      String text = card.path("text").asText();
      String eventId = events.publish(user, "task.reminder", id, task.path("version").asInt(),
          obj("planId", plan.get("id"), "taskId", id, "scheduledDate", task.get("scheduledDate"), "message", text));
      events.notify(user, "task.reminder", id, "学习任务提醒", text, eventId);
      receipt.put(round == 1 ? "first" : "second", now.toString());
      receipt.put("round", round);
      store(user, TASK + id, info);
    }
  }

  /**
   * 汇总指定日期的计划任务、督促卡片、模式和专注状态，返回当前用户督促视图。
   * <p>事务边界：只读事务，用于保持本次读取的一致视图。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param date 查询或操作对应的业务日期
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(readOnly = true)
  public ObjectNode state(String user, LocalDate date) { // 汇总指定日期的计划任务、督促卡片、模式和专注状态，返回当前用户督促视图。
    var plan = plan(user);
    var tasks = tasks(plan);
    var meta = metadata(user);
    var mode = mode(user);
    var now = Instant.now();
    var cards = arr();
    var timers = arr();
    var day = arr();
    var remainingTitles = new ArrayList<String>(3);
    JsonNode completed = null;
    int total = 0, done = 0;
    Instant nearest = null;
    for (JsonNode task : tasks) {
      String id = taskId(task);
      var info = meta.getOrDefault(id, emptyTask(id));
      Instant start = instant(info, "scheduledAt");
      if (pending(task) || "completed".equals(task.path("status").asText())) total++;
      if ("completed".equals(task.path("status").asText())) {
        done++;
        if (task.hasNonNull("completedAt") && (completed == null
            || instant(task, "completedAt").isAfter(instant(completed, "completedAt")))) completed = task;
      }
      if (!pending(task)) continue;
      if (remainingTitles.size() < 3) remainingTitles.add(title(task));
      if (task.path("scheduledDate").asText().equals(date.toString()))
        day.add(obj("id", id, "title", title(task), "scheduledAt", info.get("scheduledAt"),
            "started", info.hasNonNull("startedAt")));
      if (start != null && !start.isBefore(now) && (nearest == null || start.isBefore(nearest))) nearest = start;
      if (info.hasNonNull("startedAt")) {
        timers.add(obj("id", id, "title", title(task), "focusStart", info.get("focusStart"),
            "focusEnd", info.get("focusEnd")));
        continue;
      }
      if (start == null) continue;
      var receipt = info.path("receipts").path(start.toString());
      int round = receipt.path("round").asInt();
      if (round > receipt.path("dismissed").asInt()) {
        var target = mode == StudyMode.SCHOLAR ? recommend(task, tasks, meta, now) : task;
        cards.add(card(mode, task, target, start, round));
      }
    }
    ObjectNode feedback = completed == null ? null : feedback(user, mode, completed, done, total,
        remainingTitles, nearest, plan.path("targetDate").asText());
    return obj("mode", mode.name(), "date", date.toString(), "tasks", day, "reminders", cards,
        "timers", timers, "feedback", feedback);
  }

  /**
   * 根据任务完成数、剩余任务和最近截止时间生成完成反馈及下一步建议。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param mode 学习模式或处理模式
   * @param task 当前学习或教学任务
   * @param done 已经完成的任务数量
   * @param total 任务总数量
   * @param remainingTitles 尚未完成的任务标题集合
   * @param nearest 最近一个待处理截止时刻
   * @param deadline 任务或考试截止时间
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode feedback(String user, StudyMode mode, JsonNode task, int done, int total,
      List<String> remainingTitles, Instant nearest, String deadline) { // 根据任务完成数、剩余任务和最近截止时间生成完成反馈及下一步建议。
    String title = title(task);
    String id = taskId(task);
    String progress = "已完成 " + done + "/" + total + " 项任务。";
    String text = switch (mode) {
      case SCHOLAR -> {
        double minutes = db.list("study_events", user).stream()
            .filter(e -> e.path("event").path("taskId").asText().equals(id))
            .mapToDouble(e -> e.path("effectiveMinutes").asDouble()).sum();
        yield "已完成「" + title + "」。" + (minutes >= 1 ? "实际学习 " + Math.round(minutes) + " 分钟。"
            : minutes > 0 ? "实际学习不足 1 分钟。" : progress);
      }
      case GENTLE -> "你完成了「" + title + "」，又推进了一项学习计划。可以继续学一小步，也可以先休息。";
      case STRICT -> "「" + title + "」已完成。剩余 " + (total - done) + " 项任务。"
          + (remainingTitles.isEmpty() ? "" : "待办：" + String.join("、", remainingTitles)
              + (total - done > remainingTitles.size() ? "等。" : "。"))
          + (nearest != null ? "最近计划时间：" + display(nearest) + "。" : total > done && !deadline.isBlank() ? "计划截止：" + deadline + "。" : "");
    };
    return obj("id", id, "text", text);
  }

  /**
   * 锁定用户并校验任务存在性，执行开始、稍后提醒、完成等动作，维护幂等回执、专注及计划状态。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：VALIDATION_FAILED：请选择有效的计划开始时间；VALIDATION_FAILED：不支持此任务操作。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param taskId 计划或教学任务 ID
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public ObjectNode act(String user, String taskId, JsonNode body) { // 锁定用户并校验任务存在性，执行开始、稍后提醒、完成等动作，维护幂等回执、专注及计划状态。
    db.lockOwner(user);
    var plan = plan(user);
    var task = (ObjectNode) tasks(plan).stream().filter(t -> taskId(t).equals(taskId))
        .findFirst().orElseThrow(ApiException::missing);
    if (!pending(task)) throw ApiException.state("任务已完成或已取消，请刷新");
    String key = TASK + taskId;
    var info = db.find(TABLE, key, user).orElseGet(() -> emptyTask(taskId));
    Instant now = Instant.now();
    String action = body.path("action").asText();
    switch (action) {
      case "SCHEDULE" -> {
        if (!unstarted(task, info)) throw ApiException.state("已开始的任务不能改期");
        Instant schedule;
        try {
          schedule = OffsetDateTime.parse(body.path("scheduledAt").asText()).toInstant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        } catch (DateTimeException ex) {
          throw new ApiException(422, "VALIDATION_FAILED", "请选择有效的计划开始时间");
        }
        LocalDate date = schedule.atZone(ZONE).toLocalDate();
        require(!date.isAfter(LocalDate.parse(plan.path("targetDate").asText()))
            && !date.isBefore(today().minusYears(1)), "任务时间必须在最近一年至目标日期之间");
        if (!date.toString().equals(task.path("scheduledDate").asText())) {
          int version = plan.path("version").asInt();
          task.put("scheduledDate", date.toString());
          task.put("version", task.path("version").asInt() + 1);
          plan.put("version", version + 1);
          db.update("plans", plan.path("id").asText(), user, plan, version);
        }
        info.put("scheduledAt", schedule.toString());
      }
      case "DISMISS" -> {
        var start = instant(info, "scheduledAt");
        if (start != null && start.toString().equals(body.path("scheduledAt").asText())) {
          var receipt = info.withObject("/receipts").withObjectProperty(start.toString());
          int round = body.path("round").asInt();
          if (round > receipt.path("dismissed").asInt() && round <= receipt.path("round").asInt())
            receipt.put("dismissed", round);
        }
      }
      case "START", "CONTINUE" -> {
        boolean start = action.equals("START");
        if (start != unstarted(task, info)) throw ApiException.state("任务状态已变化，请刷新");
        Instant end = instant(info, "focusEnd");
        if (end != null && now.isBefore(end)) throw ApiException.state("当前专注仍在计时");
        focus.finish(user, taskId, info, now);
        int limit = start ? mode(user).minutes : 0;
        if (limit == 0) limit = Math.max(1, Math.min(1440, task.path("minutes").asInt(25)));
        if (start) info.put("startedAt", now.toString());
        info.put("focusStart", now.toString());
        info.put("focusEnd", now.plusSeconds(limit * 60L).toString());
        info.put("focusId", id());
      }
      case "STOP" -> focus.finish(user, taskId, info, now);
      case "COMPLETE" -> {
        plans.execute("op055", new DomainContext(user, Map.of("id", plan.path("id").asText(), "taskId", taskId),
            obj(), obj("version", task.get("version"))));
        return obj("ok", true);
      }
      default -> throw new ApiException(422, "VALIDATION_FAILED", "不支持此任务操作");
    }
    store(user, key, info);
    return obj("ok", true);
  }
}
