package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.time.*;
import java.util.*;

/**
 * BehaviorFeatureService 的业务服务契约，实现位于 impl 包。
 */
public interface BehaviorFeatureService {

  ObjectNode feature(String viewer, String role, String target, String window);

  ObjectNode tags(String viewer, String role, String target, double minConfidence);

  ObjectNode metrics(String viewer, String role, String target);

  ObjectNode batch(String viewer, String role, JsonNode body);

  ObjectNode timeline(String viewer, String role, String target, int limit, String before);

  long freshness(ObjectNode feature);
}
