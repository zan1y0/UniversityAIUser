package com.kaoyan.ai.controller.practice;

import static com.kaoyan.ai.common.util.Jsons.obj;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.practice.QuestionInteractionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

/** 题目点赞、收藏 HTTP 入口。 */
@RestController
public class QuestionInteractionController {
  private final SessionService sessions;
  private final QuestionInteractionService preferences;

  public QuestionInteractionController(SessionService sessions, QuestionInteractionService preferences) {
    this.sessions = sessions;
    this.preferences = preferences;
  }

  @GetMapping("/api/v1/practice/questions/{id}/preferences")
  public ObjectNode get(@PathVariable String id, HttpServletRequest request) {
    return envelope(preferences.get(sessions.user(request), id), request);
  }

  @PutMapping("/api/v1/practice/questions/{id}/preferences")
  public ObjectNode update(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest request) {
    return envelope(preferences.update(sessions.user(request), id, body), request);
  }

  private ObjectNode envelope(ObjectNode data, HttpServletRequest request) {
    return obj("code", "OK", "message", "操作成功", "traceId", request.getAttribute("traceId"), "data", data);
  }
}
