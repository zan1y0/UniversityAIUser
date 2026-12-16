/**
 * 文件说明：学习专注计时服务，维护任务专注过程，在完成或计时结束时协调状态与学习统计。
 */
package com.kaoyan.ai.service.study.impl;

import com.kaoyan.ai.service.study.StudyFocusService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.analytics.AnalyticsService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 学习专注计时服务，维护任务专注过程，在完成或计时结束时协调状态与学习统计。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code AnalyticsService analytics}。</p>
 */
@Service("studyFocusService")
public class StudyFocusServiceImpl implements StudyFocusService {
  private final RecordRepository db;
  private final AnalyticsService analytics;

  /**
   * 创建StudyFocusService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param analytics 学习统计服务
   */
  public StudyFocusServiceImpl(RecordRepository db, AnalyticsService analytics) { // 初始化StudyFocusService，保存依赖或初始数据。
    this.db = db;
    this.analytics = analytics;
  }

  // A completion through the existing study-plan interface closes the same timer.
  /**
   * 任务被完成时查找其活动专注记录，若存在则按当前时间结算专注过程。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param taskId 计划或教学任务 ID
   * @param now 本次处理采用的当前时刻
   */
  public void finishForCompletion(String user, String taskId, Instant now) { // 任务被完成时查找其活动专注记录，若存在则按当前时间结算专注过程。
    String key = "task:" + taskId;
    db.find("study_supervision", key, user).ifPresent(info -> {
      if (!info.hasNonNull("focusStart")) return;
      finish(user, taskId, info, now);
      int version = info.path("version").asInt();
      info.put("version", version + 1);
      db.update("study_supervision", key, user, info, version);
    });
  }

  /**
   * 根据开始和结束时间结算有效专注区间，更新元数据并协调学习统计，避免重复结算。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param taskId 计划或教学任务 ID
   * @param info 当前任务或用户的状态信息
   * @param now 本次处理采用的当前时刻
   */
  public void finish(String user, String taskId, ObjectNode info, Instant now) { // 根据开始和结束时间结算有效专注区间，更新元数据并协调学习统计，避免重复结算。
    if (!info.hasNonNull("focusStart")) return;
    Instant start = Instant.parse(info.path("focusStart").asText());
    Instant end = Instant.parse(info.path("focusEnd").asText());
    if (now.isBefore(end)) end = now;
    if (end.isAfter(start)) {
      analytics.execute("op071", new DomainContext(user, Map.of(), obj(), obj(
          "eventId", info.get("focusId"), "type", "reading", "startAt", start.toString(),
          "endAt", end.toString(), "taskId", taskId, "focusSelfReport", null)));
    }
    info.remove(List.of("focusStart", "focusId"));
    // 保留结算时间：结束时把 focusEnd 记为实际停止时刻，前端据此展示「已结束」而不是永久「计时中」。
    info.put("focusEnd", now.toString());
  }
}
