package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;

/**
 * BehaviorIngestService 的业务服务契约，实现位于 impl 包。
 */
public interface BehaviorIngestService {

  ObjectNode ingest(String user, JsonNode body);
}
