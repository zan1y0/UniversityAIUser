package com.kaoyan.ai.service.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.dispatch.dto.OperationCommand;
import com.kaoyan.ai.model.dispatch.dto.OperationResult;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 业务写入、幂等记录与响应校验共享事务的执行契约。 */
public interface OperationExecutionService {
  OperationResult execute(OperationCommand command, Supplier<JsonNode> sessionAction,
      Consumer<JsonNode> responseValidator);
}
