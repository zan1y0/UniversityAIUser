package com.kaoyan.ai.service.job;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;

/**
 * PolicyImportService 的业务服务契约，实现位于 impl 包。
 */
public interface PolicyImportService {

  void refresh() throws Exception;

  void importOfficial(ObjectNode notice, ArrayNode milestones);
}
