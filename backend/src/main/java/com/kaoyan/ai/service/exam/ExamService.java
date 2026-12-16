package com.kaoyan.ai.service.exam;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.*;
import java.util.*;

/**
 * ExamService 的业务服务契约，实现位于 impl 包。
 */
public interface ExamService {

  ObjectNode session(String user, String id);

  ObjectNode paper(String version);

  JsonNode execute(String op, DomainContext c);

  void close(String uid, String sid, int version);

  ObjectNode grade(DomainContext c);

  ObjectNode saveResult(String user, String sessionId, ObjectNode result);

  ObjectNode estimate(DomainContext c);
}
