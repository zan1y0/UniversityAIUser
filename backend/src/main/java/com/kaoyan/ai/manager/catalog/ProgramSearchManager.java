package com.kaoyan.ai.manager.catalog;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.model.catalog.dto.ProgramSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** 搜索基础能力封装：可用性短缓存、网关调用及异常转换。 */
@Component
public class ProgramSearchManager {
  private static final Logger log = LoggerFactory.getLogger(ProgramSearchManager.class);
  private static final long READY_TTL_MS = 5000;
  private static final long UNREADY_TTL_MS = 1000;
  private final ElasticsearchProperties props;
  private final ObjectProvider<ProgramSearchGateway> gateways;
  private volatile long readyUntil;
  private volatile boolean cachedReady;

  public ProgramSearchManager(ElasticsearchProperties props, ObjectProvider<ProgramSearchGateway> gateways) {
    this.props = props;
    this.gateways = gateways;
  }

  public long maxResultWindow() { return props.getMaxResultWindow(); }

  public ProgramSearchGateway requireGateway() {
    if (!props.isEnabled()) throw unavailable();
    ProgramSearchGateway gateway = gateways.getIfAvailable();
    if (gateway == null) throw unavailable();
    return gateway;
  }

  public ProgramSearchResult search(ProgramSearchGateway gateway, ProgramSearchQuery condition) {
    if (!ready(gateway)) throw unavailable();
    try {
      return gateway.search(condition);
    } catch (ApiException invalidRequest) {
      throw invalidRequest;
    } catch (RuntimeException e) {
      log.warn("Elasticsearch 查询失败，keyword={}：{}", condition.keyword(), e.getMessage());
      readyUntil = 0;
      throw unavailable();
    }
  }

  private boolean ready(ProgramSearchGateway gateway) { // 检查并短暂缓存搜索服务的可用状态。
    long now = System.currentTimeMillis();
    if (now < readyUntil) return cachedReady;
    try {
      if (gateway.ready()) {
        cachedReady = true;
        readyUntil = now + READY_TTL_MS;
        return true;
      }
    } catch (RuntimeException e) {
      log.debug("Elasticsearch 就绪检查失败：{}", e.getMessage());
    }
    cachedReady = false;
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
