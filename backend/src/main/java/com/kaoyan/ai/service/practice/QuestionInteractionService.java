package com.kaoyan.ai.service.practice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 题目偏好业务，偏好变更与行为事件在同一事务提交。 */
public interface QuestionInteractionService {
  ObjectNode get(String user, String id);
  ObjectNode update(String user, String id, JsonNode body);
}
