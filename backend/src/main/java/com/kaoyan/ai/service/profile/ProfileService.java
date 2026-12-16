package com.kaoyan.ai.service.profile;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;

/**
 * ProfileService 的业务服务契约，实现位于 impl 包。
 */
public interface ProfileService {

  ObjectNode get(String user);

  ObjectNode update(DomainContext c);
}
