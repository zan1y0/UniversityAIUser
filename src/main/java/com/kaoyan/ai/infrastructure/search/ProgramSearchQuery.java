/**
 * 文件说明：院校专业全文检索条件，关键词与原有数据库筛选条件一起传给 Elasticsearch。
 */
package com.kaoyan.ai.infrastructure.search;

/**
 * 全文检索条件。school 只在内部调用出现，HTTP 契约当前通过 major/region/year/score/difficulty 筛选。
 */
public record ProgramSearchQuery(
    String keyword,
    Integer year,
    String major,
    String school,
    String region,
    Double score,
    String difficulty,
    int page,
    int pageSize) {}
