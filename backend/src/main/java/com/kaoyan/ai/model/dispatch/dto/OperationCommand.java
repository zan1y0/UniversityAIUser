package com.kaoyan.ai.model.dispatch.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/** 契约适配后交给业务编排层的请求上下文，不依赖 Servlet。 */
public record OperationCommand(String operation, String user, Map<String, String> paths,
    ObjectNode query, JsonNode body, boolean write, String key, boolean idempotent,
    int status, Object traceId) {}
