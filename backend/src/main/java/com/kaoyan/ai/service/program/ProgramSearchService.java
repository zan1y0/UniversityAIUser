/**
 * 文件说明：院校专业搜索业务服务，空关键词走原数据库查询，非空关键词走 Elasticsearch 并保留原筛选语义。
 */
package com.kaoyan.ai.service.program;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.common.Jsons;
import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchQuery;
import com.kaoyan.ai.infrastructure.search.ProgramSearchResult;
import com.kaoyan.ai.persistence.repository.ProgramQueryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 关键词搜索入口。原筛选条件不重新解释：year 相等、region/difficulty 相等、score 含空线记录、major 字面包含。
 */
@Service
public class ProgramSearchService {
  private static final Logger log = LoggerFactory.getLogger(ProgramSearchService.class);
  private static final int KEYWORD_MAX = 100;
  private static final long READY_TTL_MS = 5000;
  private static final long UNREADY_TTL_MS = 1000;

  private final ProgramQueryRepository programs;
  private final ElasticsearchProperties props;
  private final ObjectProvider<ProgramSearchGateway> gateways;
  private volatile long readyUntil;

  public ProgramSearchService(
      ProgramQueryRepository programs,
      ElasticsearchProperties props,
      ObjectProvider<ProgramSearchGateway> gateways) { // 初始化ProgramSearchService，保存依赖或初始数据。
    this.programs = programs;
    this.props = props;
    this.gateways = gateways;
  }

  /**
   * 查询院校专业。keyword 为空白时完全沿用原仓储查询，不触碰 Elasticsearch。
   *
   * @param query 查询参数 JSON
   * @return 分页结果，字段保持 ProgramPage
   */
  public ObjectNode search(JsonNode query) { // 查询院校专业。
    String keyword = query.path("keyword").asText("").trim();
    if (keyword.isEmpty()) return programs.search(query);
    if (keyword.length() > KEYWORD_MAX) {
      throw new ApiException(400, "INVALID_REQUEST", "关键词长度不能超过 100 个字符");
    }
    if (!props.isEnabled()) throw unavailable();
    ProgramSearchGateway gateway = gateways.getIfAvailable();
    if (gateway == null) throw unavailable();

    int page = query.path("page").asInt(1);
    int pageSize = query.path("pageSize").asInt(20);
    if (page < 1 || pageSize < 1 || pageSize > 100) {
      throw new ApiException(400, "INVALID_REQUEST", "分页参数超出范围");
    }
    long from = (long) (page - 1) * pageSize;
    if (from + pageSize > props.getMaxResultWindow()) {
      throw new ApiException(400, "INVALID_REQUEST", "分页过深，请缩小范围后重试");
    }
    if (!ready(gateway)) throw unavailable();

    ProgramSearchQuery condition =
        new ProgramSearchQuery(
            keyword,
            query.path("year").asInt(),
            query.has("major") ? query.path("major").asText() : null,
            query.has("school") ? query.path("school").asText() : null,
            query.has("region") ? query.path("region").asText() : null,
            query.has("score") ? query.path("score").asDouble() : null,
            query.has("difficulty") ? query.path("difficulty").asText() : null,
            page,
            pageSize);
    try {
      ProgramSearchResult result = gateway.search(condition);
      long total = Math.min(result.total(), Integer.MAX_VALUE);
      return Jsons.obj(
          "items", result.items(), "page", page, "pageSize", pageSize, "total", (int) total);
    } catch (RuntimeException e) {
      log.warn("Elasticsearch 查询失败，keyword={}：{}", keyword, e.getMessage());
      readyUntil = 0;
      throw unavailable();
    }
  }

  private boolean ready(ProgramSearchGateway gateway) { // 检查并短暂缓存搜索服务的可用状态。
    long now = System.currentTimeMillis();
    if (now < readyUntil) return true;
    try {
      if (gateway.ready()) {
        readyUntil = now + READY_TTL_MS;
        return true;
      }
    } catch (RuntimeException e) {
      log.debug("Elasticsearch 就绪检查失败：{}", e.getMessage());
    }
    readyUntil = now + UNREADY_TTL_MS;
    return false;
  }

  private static ApiException unavailable() { // 构造搜索依赖不可用的统一业务异常。
    return new ApiException(
        503,
        "DEPENDENCY_UNAVAILABLE",
        "全文搜索暂不可用，请稍后重试或使用筛选条件查询");
  }
}
