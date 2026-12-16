package com.kaoyan.ai.service.study;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;

/**
 * StudySupervisionService 的业务服务契约，实现位于 impl 包。
 */
public interface StudySupervisionService {

  ObjectNode settings(String user);

  ObjectNode saveMode(String user, String value);

  ObjectNode state(String user, LocalDate date);

  ObjectNode act(String user, String taskId, JsonNode body);

  void scan(String user, ObjectNode plan, Instant now);
}
