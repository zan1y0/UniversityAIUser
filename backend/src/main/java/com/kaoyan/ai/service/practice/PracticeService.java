package com.kaoyan.ai.service.practice;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.*;
import java.util.*;

/**
 * PracticeService 的业务服务契约，实现位于 impl 包。
 */
public interface PracticeService {

  void validateAnswer(JsonNode question, JsonNode answer);

  boolean correct(JsonNode expected, JsonNode answer);

  JsonNode execute(String op, DomainContext c);

  void replayStoredAnswer(String user, ObjectNode saved);
}
