package com.kaoyan.ai.service.profile;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.time.*;
import java.util.*;

/**
 * AvatarService 的业务服务契约，实现位于 impl 包。
 */
public interface AvatarService {

  public static final String SHAPE = "11000000-0000-4000-8000-000000000001";

  String studyMode(String user);

  void saveStudyMode(String user, String mode);

  JsonNode execute(String op, DomainContext c);
}
