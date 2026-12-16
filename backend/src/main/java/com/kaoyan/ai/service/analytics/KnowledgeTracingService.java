package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.LocalDate;
import java.util.*;

/**
 * KnowledgeTracingService 的业务服务契约，实现位于 impl 包。
 */
public interface KnowledgeTracingService {

  JsonNode execute(String op, DomainContext context);

  void applyLegacy(String user, String subject, LocalDate from, LocalDate to,
        String operation, ObjectNode response);

}
