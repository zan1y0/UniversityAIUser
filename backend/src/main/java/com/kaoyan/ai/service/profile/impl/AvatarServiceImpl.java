/**
 * 文件说明：虚拟导学助手业务服务，维护助手偏好、学习模式及互动相关数据，按操作标识处理请求。
 */
package com.kaoyan.ai.service.profile.impl;

import com.kaoyan.ai.service.profile.AvatarService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 虚拟导学助手业务服务，维护助手偏好、学习模式及互动相关数据，按操作标识处理请求。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}。</p>
 */
@Service("avatarService")
public class AvatarServiceImpl implements AvatarService {
  
  private final RecordRepository db;
  private final String publicBaseUrl;

  /**
   * 创建AvatarService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param publicBaseUrl 服务对外基地址，用于拼装头像静态资源的绝对 URL
   */
  public AvatarServiceImpl(
      RecordRepository db,
      @Value("${app.public-base-url:http://127.0.0.1:8080}") String publicBaseUrl) { // 初始化AvatarService，保存依赖或初始数据。
    this.db = db;
    this.publicBaseUrl = publicBaseUrl.endsWith("/") ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
  }

  /**
   * 构造导学助手默认设置，供用户尚未保存偏好时使用。
   *
   * @param table 白名单业务表名
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode defaultSettings(String table, String user) { // 构造导学助手默认设置，供用户尚未保存偏好时使用。
    var old = db.find(table, user, user);
    if (old.isPresent()) return old.get();
    ObjectNode n =
        table.equals("avatar_preferences")
            ? obj(
                "shapeId",
                SHAPE,
                "mode",
                "gentle",
                "voice",
                "zh-CN",
                "reminderTime",
                "20:00",
                "version",
                1)
            : obj("enabled", true, "time", "20:00", "mode", "gentle", "version", 1);
    return n;
  }

  /**
   * 读取当前用户学习模式，未设置时使用约定默认值。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String studyMode(String user) { // 读取当前用户学习模式，未设置时使用约定默认值。
    return defaultSettings("avatar_preferences", user).path("mode").asText("gentle");
  }

  // Callers that change settings already hold the owner lock.
  /**
   * 更新当前用户的学习模式设置，供助手及督促服务共享。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param mode 学习模式或处理模式
   */
  public void saveStudyMode(String user, String mode) { // 更新当前用户的学习模式设置，供助手及督促服务共享。
    ObjectNode value = defaultSettings("avatar_preferences", user);
    if (value.path("mode").asText().equals(mode) &&
        db.find("avatar_preferences", user, user).isPresent()) return;
    value.put("mode", mode);
    saveSettings("avatar_preferences", user, value, value.path("version").asInt());
  }

  /**
   * 持久化导学助手偏好，维护用户归属和资源版本。
   *
   * @param table 白名单业务表名
   * @param user 当前用户或记录所属用户的 ID
   * @param value 待校验、转换或保存的值
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   */
  private void saveSettings(String table, String user, ObjectNode value, int version) { // 持久化导学助手偏好，维护用户归属和资源版本。
    value.put("version", version + 1);
    if (db.find(table, user, user).isPresent()) db.update(table, user, user, value, version);
    else db.create(table, user, user, value);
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
      case "op011" ->
          obj(
              "items",
              !c.query().has("shapeId") || c.q("shapeId").equals(SHAPE)
                  ? arr(
                      obj(
                          "shapeId",
                          SHAPE,
                          "name",
                          "研途助教",
                          "previewUrl",
                          publicBaseUrl + "/assets/avatar.svg",
                          "assetUrl",
                          publicBaseUrl + "/assets/avatar.svg",
                          "actionCodes",
                          arr("idle", "speak", "encourage", "remind", "celebrate"),
                          "voices",
                          arr("zh-CN")))
                  : arr());
      case "op012" -> defaultSettings("avatar_preferences", c.user());
      case "op017" -> defaultSettings("reminder_preferences", c.user()).put("mode", studyMode(c.user()));
      case "op013", "op018" -> {
        String table = op.equals("op013") ? "avatar_preferences" : "reminder_preferences";
        ObjectNode p = defaultSettings(table, c.user());
        int v = p.path("version").asInt();
        version(p, c.integer("version"));
        if (op.equals("op013"))
          require(c.b("shapeId").equals(SHAPE) && c.b("voice").equals("zh-CN"), "形象或语音选项不存在");
        ObjectNode n = (ObjectNode) c.body().deepCopy();
        saveSettings(table, c.user(), n, v);
        if (op.equals("op018")) saveStudyMode(c.user(), c.b("mode"));
        yield n;
      }
      case "op015" -> {
        LocalDate date = LocalDate.parse(c.b("localDate"));
        require(date.equals(today()), "只能按当前中国标准日期打卡");
        String key = c.user() + ":" + date;
        var old = db.find("checkins", key, c.user());
        if (old.isPresent()) yield old.get();
        int streak = 1;
        var prev = db.find("checkins", c.user() + ":" + date.minusDays(1), c.user());
        if (prev.isPresent()) streak = Math.min(3660, prev.get().path("streakDays").asInt() + 1);
        ObjectNode n =
            obj("id", id(), "localDate", date.toString(), "streakDays", streak, "createdAt", now());
        db.create("checkins", key, c.user(), n);
        yield n;
      }
      case "op016" -> {
        int planned = 0, completed = 0;
        ArrayNode overdue = arr();
        LocalDate date = LocalDate.parse(c.q("date"));
        for (ObjectNode p : db.list("plans", c.user()))
          if (p.path("status").asText().equals("active"))
            for (JsonNode t : p.path("tasks")) {
              if (t.path("scheduledDate").asText().equals(date.toString())) {
                planned++;
                if (t.path("status").asText().equals("completed")) completed++;
              }
              if (!t.path("status").asText().equals("completed")
                  && LocalDate.parse(t.path("scheduledDate").asText()).isBefore(date))
                overdue.add(t.get("id"));
            }
        yield obj(
            "date",
            date.toString(),
            "plannedTasks",
            planned,
            "completedTasks",
            completed,
            "overdueTaskIds",
            overdue,
            "message",
            planned == 0 ? "先确认学习计划，再逐步推进。" : "今天已完成 " + completed + " / " + planned + " 项任务。",
            "mode",
            studyMode(c.user()));
      }
      default -> throw new IllegalArgumentException(op);
    };
  }
}
