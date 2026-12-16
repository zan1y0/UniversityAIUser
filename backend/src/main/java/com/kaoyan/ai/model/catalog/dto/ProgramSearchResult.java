/**
 * 文件说明：院校专业全文检索结果，包含当前页原始 program 文档与精确命中总数。
 */
package com.kaoyan.ai.model.catalog.dto;

import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * 全文检索分页结果。
 *
 * @param items 当前页的公开 program 文档
 * @param total 符合条件的精确文档总数
 */
public record ProgramSearchResult(ArrayNode items, long total, boolean hasMore, String nextCursor) {
  public ProgramSearchResult(ArrayNode items,long total) {this(items,total,false,null);}
}
