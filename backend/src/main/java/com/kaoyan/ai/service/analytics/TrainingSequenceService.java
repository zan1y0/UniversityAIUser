package com.kaoyan.ai.service.analytics;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.Instant;
import java.util.*;

/**
 * TrainingSequenceService 的业务服务契约，实现位于 impl 包。
 */
public interface TrainingSequenceService {

  ObjectNode export(DomainContext c);

  List<ObjectNode> sequence(String user, String subject, Instant cutoff);
}
