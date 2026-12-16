package com.kaoyan.ai.service.news;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.*;

/**
 * NewsService 的业务服务契约，实现位于 impl 包。
 */
public interface NewsService {

  JsonNode execute(String op, DomainContext c);
}
