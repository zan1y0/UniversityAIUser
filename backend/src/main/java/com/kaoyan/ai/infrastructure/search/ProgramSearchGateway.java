/**
 * 文件说明：全文搜索 Elasticsearch 网关，隔离索引管理、查询与批量写入的 HTTP 细节。
 */
package com.kaoyan.ai.infrastructure.search;

import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.model.catalog.dto.ProgramSearchResult;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * 全文搜索网关。实现必须保留 Elasticsearch 的认证与 TLS，不向调用方暴露内部异常细节。
 */
public interface ProgramSearchGateway {
  /** 检查集群可用且读别名已存在。 */
  boolean ready(); // 检查集群可用且读别名已存在。

  /** 只检查集群可用，允许读别名尚未创建（首次重建使用）。 */
  boolean clusterReady(); // 只检查集群可用，允许读别名尚未创建（首次重建使用）。

  /** 执行关键词与原有筛选条件组合的分页查询。 */
  ProgramSearchResult search(ProgramSearchQuery query); // 执行关键词与原有筛选条件组合的分页查询。

  /** 创建索引，使用 cjk 分词与显式 mapping。 */
  void createIndex(String index); // 创建索引，使用 cjk 分词与显式 mapping。

  /** 删除应用自建索引；不用于未知索引。 */
  void deleteIndex(String index); // 删除应用自建索引。

  /** 判断索引是否存在。 */
  boolean indexExists(String index); // 判断索引是否存在。

  /** 批量写入、更新或删除文档，返回成功条数；部分失败抛出异常而不是误报成功。 */
  int bulk(String index, List<ProgramDocument> upserts, List<String> deletes); // 批量写入、更新或删除文档，返回成功条数。

  /** 刷新索引使刚写入的文档可搜索。 */
  void refresh(String index); // 刷新索引使刚写入的文档可搜索。

  /** 读取索引文档数。 */
  long count(String index); // 读取索引文档数。

  /** 按 ID 逐项核对 _source，数量相等不足以证明内容一致。 */
  void verifyDocuments(String index, List<ProgramDocument> documents);

  /** 原子切换读别名到新索引，移除旧别名目标。 */
  void swapAlias(String alias, String newIndex); // 原子切换读别名到新索引，移除旧别名目标。

  /** 查询别名当前是否指向指定索引，用于切换响应超时后的状态确认。 */
  boolean aliasPointsTo(String alias, String index); // 查询别名当前是否指向指定索引，用于切换响应超时后的状态确认。

  /**
   * 待写入的文档。
   *
   * @param id 稳定业务 ID
   * @param document 索引文档 JSON，包含可检索字段与原始 program
   */
  record ProgramDocument(String id, JsonNode document) {}
}
