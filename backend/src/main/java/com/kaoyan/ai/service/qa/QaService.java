package com.kaoyan.ai.service.qa;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.*;

/**
 * QaService 的业务服务契约，实现位于 impl 包。
 */
public interface QaService {

  JsonNode execute(String op, DomainContext c);

  ObjectNode prepareMessage(DomainContext c);

  String context(DomainContext c);
}
