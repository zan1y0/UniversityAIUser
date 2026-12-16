package com.kaoyan.ai.service.practice;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;

/**
 * RecommendationService 的业务服务契约，实现位于 impl 包。
 */
public interface RecommendationService {

  ObjectNode recommendations(
        String user, String subjectId, String knowledgeId, String kind, String attemptId, int requestedLimit);

  ObjectNode start(String user, String batchId);

  ObjectNode status(String user, String subjectId, String knowledgeId, String kind, String attemptId);

  ObjectNode track(String user, String batchId, JsonNode body);
}
