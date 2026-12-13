/**
 * 文件说明：题目点赞、收藏以登录学生为边界持久保存，成功变更与行为事件在同一事务提交。
 */
package com.kaoyan.ai.api.controller;

import static com.kaoyan.ai.common.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.infrastructure.learning.LearningEventOutbox;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.catalog.CatalogService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

/** 题目点赞、收藏以登录学生为边界持久保存，成功变更与行为事件在同一事务提交。 */
@RestController
public class QuestionInteractionController {
  private final SessionService sessions;
  private final RecordRepository db;
  private final CatalogService catalog;
  private final LearningEventOutbox outbox;

  public QuestionInteractionController(SessionService sessions, RecordRepository db,
      CatalogService catalog, LearningEventOutbox outbox) { // 初始化QuestionInteractionController，保存依赖或初始数据。
    this.sessions = sessions; this.db = db; this.catalog = catalog; this.outbox = outbox;
  }

  @GetMapping("/api/v1/practice/questions/{id}/preferences")
  public ObjectNode get(@PathVariable String id, HttpServletRequest request) { // 查询当前用户对指定题目的点赞和收藏状态。
    String user = sessions.user(request);
    catalog.questionVersion(id);
    return envelope(preferences(user, id), request);
  }

  @PutMapping("/api/v1/practice/questions/{id}/preferences")
  @Transactional
  public ObjectNode update(@PathVariable String id, @RequestBody JsonNode body,
      HttpServletRequest request) { // 校验并更新当前用户对指定题目的点赞或收藏状态。
    String user = sessions.user(request);
    String action = body.path("action").asText();
    if ((!action.equals("liked") && !action.equals("favorite")) || !body.path("value").isBoolean())
      throw new ApiException(422, "VALIDATION_FAILED", "请选择点赞或收藏及有效状态");
    ObjectNode question = (ObjectNode) catalog.questionVersion(id).path("question");
    ObjectNode preference = preferences(user, id);
    String key = preferenceId(user, id);
    boolean value = body.path("value").asBoolean();
    if (preference.path(action).asBoolean() != value) {
      boolean exists = db.find("question_preferences", key, user).isPresent();
      int version = exists ? db.version("question_preferences", key, user) : 0;
      preference.put(action, value);
      preference.put("version", version + 1);
      preference.put("questionVersionId", id);
      if (exists) db.update("question_preferences", key, user, preference, version);
      else db.create("question_preferences", key, user, preference);
      String eventId = UUID.randomUUID().toString();
      String eventType = action.equals("liked") ? "like_toggle" : "favorite_toggle";
      ObjectNode event = obj("eventId", eventId, "eventType", eventType, "name", eventType,
          "userId", user, "itemId", id, "itemType", "question", "timestamp", now(),
          "receivedAt", now(), "sessionId", body.path("sessionId").asText(""),
          "source", "question", "subjectId", question.path("subjectId"),
          "knowledgeId", question.path("knowledgeId"), "action", value ? "add" : "remove");
      db.create("behavior_events", eventId, user, event);
      outbox.enqueue(user, eventType, event);
    }
    return envelope(preference, request);
  }

  private ObjectNode preferences(String user, String question) { // 读取用户的题目偏好，未设置时返回未点赞、未收藏。
    return db.find("question_preferences", preferenceId(user, question), user)
        .orElseGet(() -> obj("liked", false, "favorite", false));
  }

  private String preferenceId(String user, String question) { // 根据用户和题目标识生成稳定的偏好记录 ID。
    return UUID.nameUUIDFromBytes((user + "|" + question).getBytes(StandardCharsets.UTF_8)).toString();
  }

  private ObjectNode envelope(ObjectNode data, HttpServletRequest request) { // 将题目偏好封装为包含追踪标识的统一响应。
    return obj("code", "OK", "message", "操作成功", "traceId", request.getAttribute("traceId"), "data", data);
  }
}
