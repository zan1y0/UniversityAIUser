package com.kaoyan.ai.service.catalog.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.converter.catalog.ProgramConverter;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.manager.catalog.ProgramSearchManager;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.repository.catalog.ProgramQueryRepository;
import com.kaoyan.ai.service.catalog.ProgramSearchService;
import org.springframework.stereotype.Service;

/** 院校搜索业务：保留空关键词数据库查询及原有筛选、分页校验语义。 */
@Service("programSearchService")
public class ProgramSearchServiceImpl implements ProgramSearchService {
  private static final int KEYWORD_MAX = 100;
  private final ProgramQueryRepository programs;
  private final ProgramSearchManager search;

  public ProgramSearchServiceImpl(ProgramQueryRepository programs, ProgramSearchManager search) {
    this.programs = programs;
    this.search = search;
  }

  @Override
  public ObjectNode search(JsonNode query) {
    ProgramSearchQuery condition = ProgramConverter.query(query);
    if (query.path("scoreGap").asBoolean(false)
        && (condition.score() == null || !condition.keyword().isEmpty())) {
      throw new ApiException(400, "INVALID_REQUEST", "分差梯度查询需要参考分数，且不支持全文关键词");
    }
    if (query.path("schoolExact").asBoolean(false) && !condition.keyword().isEmpty()) {
      throw new ApiException(400, "INVALID_REQUEST", "学校精确筛选不能与全文关键词同时使用");
    }
    if (condition.keyword().isEmpty()) return programs.search(query);
    if (condition.keyword().length() > KEYWORD_MAX) {
      throw new ApiException(400, "INVALID_REQUEST", "关键词长度不能超过 100 个字符");
    }
    ProgramSearchGateway gateway = search.requireGateway();
    if (condition.page() < 1 || condition.pageSize() < 1 || condition.pageSize() > 100) {
      throw new ApiException(400, "INVALID_REQUEST", "分页参数超出范围");
    }
    long from = (long) (condition.page() - 1) * condition.pageSize();
    if (condition.cursor()==null && from + condition.pageSize() > search.maxResultWindow()) {
      throw new ApiException(400, "INVALID_REQUEST", "分页过深，请缩小范围后重试");
    }
    return ProgramConverter.page(search.search(gateway, condition), condition);
  }
}
