package com.kaoyan.ai.service.interview;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;

/**
 * InterviewService 的业务服务契约，实现位于 impl 包。
 */
public interface InterviewService {

  JsonNode execute(String op, DomainContext c);

  void ensureRunning(DomainContext c);

  void finish(DomainContext c);
}
