/**
 * 文件说明：行为特征计算，把原始行为事件聚合为指标与画像标签，供本地兜底聚合与 Flink 作业复用同一口径。
 */
package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.time.*;
import java.util.*;

/**
 * 行为特征计算：输入近 7 天事件，输出指标快照与画像标签。
 * <p>口径约束：只使用行为事件，不读取用户自报的学习事实（op071）或业务表。</p>
 */
public final class BehaviorMetrics {
  private static final Set<String> STUDY_PAGES = Set.of(
      "/public-courses", "/professional-courses", "/qa", "/practice", "/planning", "/exams",
      "/interview");

  private BehaviorMetrics() { // 限制工具类实例化。
  }

  /**
   * 计算特征指标。
   *
   * @param events 事件的 payload 列表，按 occurredAt 升序或乱序均可
   * @return 指标 JSON
   */
  public static Computed compute(List<ObjectNode> events) { // 计算特征指标。
    LocalDate today = LocalDate.now(ZONE);
    LocalDate from = today.minusDays(6);
    List<Timed> list = new ArrayList<>();
    for (ObjectNode e : events) {
      Instant at = instant(e.path("occurredAt").asText(""));
      if (at == null) continue;
      list.add(new Timed(at, e));
    }
    list.sort(Comparator.comparing(Timed::at));

    long studyTodayMs = 0, study7dMs = 0;
    Set<LocalDate> activeDays = new TreeSet<>();
    List<Double> answerSeconds = new ArrayList<>();
    int answerCount = 0, answerCorrect = 0;
    int qaCount = 0, qaCancelled = 0;
    int planTasks = 0, planDone = 0, taskEdits = 0;
    int examStart = 0, examLeave = 0;
    int schoolSearch = 0, schoolCompare = 0;
    int apiErrors = 0;
    int nightMs = 0, weekendMs = 0, totalStudyMs = 0;
    Instant lastEventAt = null;

    for (Timed t : list) {
      ObjectNode e = t.node();
      LocalDate d = t.at().atZone(ZONE).toLocalDate();
      if (d.isBefore(from) || d.isAfter(today)) continue;
      activeDays.add(d);
      if (lastEventAt == null || t.at().isAfter(lastEventAt)) lastEventAt = t.at();
      String name = e.path("name").asText("");
      JsonNode props = e.path("props");
      String page = e.path("page").asText("");

      if ("page_leave".equals(name) && STUDY_PAGES.contains(page)) {
        long dwell = Math.max(0, props.path("dwellMs").asLong(0));
        totalStudyMs += dwell;
        if (d.equals(today)) studyTodayMs += dwell;
        study7dMs += dwell;
        int hour = t.at().atZone(ZONE).getHour();
        if (hour >= 22 || hour < 2) nightMs += dwell;
        DayOfWeek dow = d.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) weekendMs += dwell;
      }
      switch (name) {
        case "answer_submit" -> {
          answerCount++;
          if (props.path("correct").asBoolean(false)) answerCorrect++;
          answerSeconds.add(Math.max(0, props.path("elapsedMs").asDouble(0)) / 1000.0);
        }
        case "qa_ask" -> {
          qaCount++;
          if (props.path("cancelled").asBoolean(false)) qaCancelled++;
        }
        case "plan_confirm" -> planTasks += Math.max(0, props.path("taskCount").asInt(0));
        case "plan_generate" -> {
          if (planTasks == 0) planTasks += Math.max(0, props.path("taskCount").asInt(0));
        }
        case "task_complete" -> planDone++;
        case "task_edit" -> taskEdits++;
        case "exam_session" -> {
          String phase = props.path("phase").asText("");
          if ("start".equals(phase)) examStart++;
          if ("leave".equals(phase)) examLeave++;
        }
        case "school_search" -> schoolSearch++;
        case "school_compare" -> schoolCompare++;
        case "api_error" -> apiErrors++;
        default -> {
        }
      }
    }

    int streak = 0;
    LocalDate cursor = activeDays.contains(today) ? today : today.minusDays(1);
    while (activeDays.contains(cursor)) {
      streak++;
      cursor = cursor.minusDays(1);
    }

    double accuracy = answerCount >= 10 ? answerCorrect / (double) answerCount : Double.NaN;
    double avgAnswer = answerSeconds.isEmpty() ? Double.NaN : average(answerSeconds);
    double medianAnswer = answerSeconds.isEmpty() ? Double.NaN : median(answerSeconds);
    double studyHours = study7dMs / 3600000.0;
    double qaPerHour = studyHours > 0 ? qaCount / studyHours : Double.NaN;
    double cancelRate = qaCount > 0 ? qaCancelled / (double) qaCount : 0;
    double completion = planTasks > 0 ? Math.min(1, planDone / (double) planTasks) : Double.NaN;
    double escapeRate = (examStart + examLeave) > 0 ? examLeave / (double) (examStart + examLeave)
        : Double.NaN;
    double friction = frictionScore(list);
    double aiDependency = aiDependency(qaPerHour, cancelRate, answerCount);
    double churnRisk = clamp(0.6 * (1 - activeDays.size() / 7.0) + 0.4 * friction);

    ObjectNode m = obj();
    m.put("studyMinutesToday", Math.round(studyTodayMs / 60000.0));
    m.put("studyMinutes7d", Math.round(study7dMs / 60000.0));
    m.put("activeDays7d", activeDays.size());
    m.put("currentStreakDays", streak);
    putNullable(m, "practiceAccuracy7d", accuracy);
    putNullable(m, "avgAnswerSeconds7d", avgAnswer);
    putNullable(m, "qaCallsPerStudyHour7d", qaPerHour);
    m.put("aiDependencyScore", round(aiDependency));
    putNullable(m, "planCompletionRate7d", completion);
    putNullable(m, "mockExamEscapeRate", escapeRate);
    m.put("frictionScore", round(friction));
    m.put("churnRisk", round(churnRisk));
    if (lastEventAt == null) m.putNull("lastEventAt");
    else m.put("lastEventAt", lastEventAt.toString());

    ObjectNode extra = obj();
    extra.put("nightRatio", totalStudyMs > 0 ? nightMs / (double) totalStudyMs : 0);
    extra.put("weekendRatio", totalStudyMs > 0 ? weekendMs / (double) totalStudyMs : 0);
    extra.put("medianAnswerSeconds", Double.isNaN(medianAnswer) ? -1 : medianAnswer);
    extra.put("cancelRate", cancelRate);
    extra.put("taskEditRatio", planTasks > 0 ? taskEdits / (double) planTasks : 0);
    extra.put("schoolSearch", schoolSearch);
    extra.put("schoolCompare", schoolCompare);
    extra.put("apiErrors", apiErrors);
    extra.put("eventCount", list.size());
    extra.put("aiDependency", aiDependency);
    extra.put("escapeRate", Double.isNaN(escapeRate) ? -1 : escapeRate);
    extra.put("completion", Double.isNaN(completion) ? -1 : completion);
    extra.put("accuracy", Double.isNaN(accuracy) ? -1 : accuracy);
    extra.put("medianAnswer", Double.isNaN(medianAnswer) ? -1 : medianAnswer);
    return new Computed(m, extra);
  }

  /**
   * 生成写入特征表的完整快照，包含指标、标签与数据来源标注。
   *
   * @param events 事件的 payload 列表
   * @param uid 用户 ID
   * @return 特征快照
   */
  public static ObjectNode snapshot(List<ObjectNode> events, String uid) { // 生成写入特征表的完整快照，包含指标、标签与数据来源标注。
    Computed computed = compute(events);
    ObjectNode payload = obj();
    payload.put("userId", uid);
    payload.put("computedAt", Instant.now().toString());
    payload.put("window", "7d");
    payload.put("dataSource", "USER_BEHAVIOR_TRACKING");
    payload.put("derivedFrom", "behavior_events");
    payload.set("metrics", computed.metrics());
    payload.set("tags", tags(computed.metrics(), computed.extras()));
    return payload;
  }

  public record Computed(ObjectNode metrics, ObjectNode extras) {}

  /**
   * 依据指标与辅助统计推导画像标签。
   *
   * @param metrics 指标 JSON
   * @param extras 辅助统计 JSON
   * @return 标签数组
   */
  public static ArrayNode tags(ObjectNode metrics, ObjectNode extras) { // 依据指标与辅助统计推导画像标签。
    ArrayNode tags = arr();
    String computedAt = metrics.path("lastEventAt").isTextual()
        ? metrics.path("lastEventAt").asText() : Instant.now().toString();
    int activeDays = metrics.path("activeDays7d").asInt(0);
    double completion = extras.path("completion").asDouble(-1);
    if (activeDays >= 5 && completion >= 0.7) tags.add(tag("STEADY_LEARNER", "稳定坚持型", 0.85, computedAt));
    if (extras.path("weekendRatio").asDouble(0) > 0.5) tags.add(tag("WEEKEND_CRAMMER", "周末突击型", 0.8, computedAt));
    if (extras.path("nightRatio").asDouble(0) > 0.4) tags.add(tag("NIGHT_OWL", "深夜型", 0.8, computedAt));
    double qaPerHour = metrics.path("qaCallsPerStudyHour7d").isNumber()
        ? metrics.path("qaCallsPerStudyHour7d").asDouble() : 0;
    if (qaPerHour > 3 && extras.path("cancelRate").asDouble(0) < 0.1) tags.add(tag("AI_DEPENDENT", "AI 高依赖", 0.78, computedAt));
    double medianAnswer = extras.path("medianAnswer").asDouble(-1);
    double accuracy = extras.path("accuracy").asDouble(-1);
    if (medianAnswer >= 0 && medianAnswer < 15 && accuracy >= 0 && accuracy < 0.5) tags.add(tag("INEFFICIENT_PRACTICE", "低效刷题型", 0.75, computedAt));
    if (extras.path("escapeRate").asDouble(-1) > 0.5) tags.add(tag("EXAM_AVOIDER", "模考逃避型", 0.8, computedAt));
    if (extras.path("taskEditRatio").asDouble(0) > 0.5) tags.add(tag("PLAN_DEVIATOR", "计划高偏差", 0.72, computedAt));
    if (extras.path("schoolSearch").asInt(0) >= 5 && extras.path("schoolCompare").asInt(0) == 0) tags.add(tag("DECISION_HESITANT", "决策犹豫型", 0.7, computedAt));
    if (metrics.path("frictionScore").asDouble(0) > 0.3) tags.add(tag("FRICTION_RISK", "摩擦流失", 0.75, computedAt));
    if (extras.path("eventCount").asInt(0) < 50) tags.add(tag("NEW_USER", "新用户", 0.9, computedAt));
    if (extras.path("eventCount").asInt(0) == 0) tags.add(tag("DORMANT", "沉默用户", 0.95, computedAt));
    return tags;
  }

  private static ObjectNode tag(String code, String label, double confidence, String computedAt) { // 根据行为指标生成用户特征标签。
    return obj("code", code, "label", label, "confidence", round(confidence), "computedAt", computedAt);
  }

  private static double frictionScore(List<Timed> list) { // 根据接口错误后的页面返回情况计算使用阻力分数。
    int errors = 0, lost = 0;
    for (int i = 0; i < list.size(); i++) {
      if (!"api_error".equals(list.get(i).node().path("name").asText())) continue;
      errors++;
      Instant until = list.get(i).at().plusSeconds(300);
      boolean returned = false;
      for (int j = i + 1; j < list.size() && list.get(j).at().isBefore(until); j++)
        if ("page_view".equals(list.get(j).node().path("name").asText())) {
          returned = true;
          break;
        }
      if (!returned) lost++;
    }
    return errors == 0 ? 0 : clamp(lost / (double) errors);
  }

  private static double aiDependency(double qaPerHour, double cancelRate, int answerCount) { // 根据答疑频率、取消率和作答数量计算 AI 依赖指标。
    if (Double.isNaN(qaPerHour)) return answerCount == 0 ? 0.5 : 0.1;
    double frequency = clamp(qaPerHour / 3.0);
    double giveUp = clamp(cancelRate);
    return clamp(0.4 * frequency + 0.3 * giveUp + 0.3 * (answerCount == 0 ? 1 : 0.2));
  }

  private static void putNullable(ObjectNode n, String field, double value) { // 将数值写入 JSON，无法表示的数值写为空值。
    if (Double.isNaN(value) || Double.isInfinite(value)) n.putNull(field);
    else n.put(field, round(value));
  }

  private static double average(List<Double> values) { // 计算数值列表的平均值。
    double sum = 0;
    for (double v : values) sum += v;
    return sum / values.size();
  }

  private static double median(List<Double> values) { // 计算数值列表的中位数。
    List<Double> copy = new ArrayList<>(values);
    Collections.sort(copy);
    int n = copy.size();
    return n % 2 == 1 ? copy.get(n / 2) : (copy.get(n / 2 - 1) + copy.get(n / 2)) / 2;
  }

  private static double clamp(double v) { // 将指标限制在零到一之间。
    return Math.max(0, Math.min(1, v));
  }

  private static double round(double v) { // 将指标四舍五入保留三位小数。
    return Math.round(v * 1000) / 1000.0;
  }

  private static Instant instant(String text) { // 解析时间字符串，无效时返回空值。
    try {
      return Instant.parse(text);
    } catch (Exception e) {
      return null;
    }
  }

  private record Timed(Instant at, ObjectNode node) {}
}
