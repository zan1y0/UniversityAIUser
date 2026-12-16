package com.kaoyan.ai.service.job;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;

/**
 * JobService 的业务服务契约，实现位于 impl 包。
 */
public interface JobService {

  ObjectNode enqueue(String op, String kind, DomainContext c, String resource);

  ObjectNode get(String uid, String jid);
}
