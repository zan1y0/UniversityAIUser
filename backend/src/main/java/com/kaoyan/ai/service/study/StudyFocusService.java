package com.kaoyan.ai.service.study;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;

/**
 * StudyFocusService 的业务服务契约，实现位于 impl 包。
 */
public interface StudyFocusService {

  void finishForCompletion(String user, String taskId, Instant now);

  void finish(String user, String taskId, ObjectNode info, Instant now);
}
