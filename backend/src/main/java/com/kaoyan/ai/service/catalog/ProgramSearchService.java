package com.kaoyan.ai.service.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * ProgramSearchService 的业务服务契约，实现位于 impl 包。
 */
public interface ProgramSearchService {

  ObjectNode search(JsonNode query);
}
