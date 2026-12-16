package com.kaoyan.ai.service.exam;

import static com.kaoyan.ai.common.util.Jsons.*;

/**
 * ExamDeadlineService 的业务服务契约，实现位于 impl 包。
 */
public interface ExamDeadlineService {

  void closeExpired();
}
