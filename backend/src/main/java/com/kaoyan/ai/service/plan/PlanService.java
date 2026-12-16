package com.kaoyan.ai.service.plan;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.*;
import java.util.*;

/**
 * PlanService 的业务服务契约，实现位于 impl 包。
 */
public interface PlanService {

  ObjectNode get(String user, String id);

  ObjectNode generate(DomainContext c, String replaceId);

  ObjectNode progress(String user, ObjectNode plan, String range);

  JsonNode execute(String op, DomainContext c);

  JsonNode adjustment(DomainContext c);
}
