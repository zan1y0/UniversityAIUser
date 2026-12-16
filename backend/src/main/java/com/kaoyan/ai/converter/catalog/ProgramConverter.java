package com.kaoyan.ai.converter.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.model.catalog.dto.ProgramSearchResult;

/** 搜索契约与内部查询、分页对象之间的纯转换。 */
public final class ProgramConverter {
  private ProgramConverter() {}

  public static ProgramSearchQuery query(JsonNode query) {
    return new ProgramSearchQuery(query.path("keyword").asText("").trim(), query.path("year").asInt(),
        query.has("major") ? query.path("major").asText() : null,
        query.has("school") ? query.path("school").asText() : null,
        query.has("region") ? query.path("region").asText() : null,
        query.has("score") ? query.path("score").asDouble() : null,
        query.has("difficulty") ? query.path("difficulty").asText() : null,
        query.path("page").asInt(1), query.path("pageSize").asInt(20),query.path("cursor").asText(null));
  }

  public static ObjectNode page(ProgramSearchResult result, ProgramSearchQuery query) {
    long total = Math.min(result.total(), Integer.MAX_VALUE);
    return Jsons.obj("items", result.items(), "page", query.page(),
        "pageSize", query.pageSize(), "total", (int) total,"hasMore",result.hasMore(),"nextCursor",result.nextCursor());
  }
}
