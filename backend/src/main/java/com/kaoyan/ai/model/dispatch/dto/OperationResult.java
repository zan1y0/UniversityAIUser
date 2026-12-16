package com.kaoyan.ai.model.dispatch.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** 业务执行状态和响应正文，HTTP 适配由 Web 层完成。 */
public record OperationResult(int status, JsonNode body) {}
