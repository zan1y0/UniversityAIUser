package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;

/** ES HTTP 200 不等于结果完整。所有搜索和 Bulk 调用共用严格响应校验。 */
public final class SearchResponseValidator {
  private SearchResponseValidator() {}

  public static JsonNode hits(JsonNode response) {
    if (response == null || !response.isObject()
        || !response.path("timed_out").isBoolean() || response.path("timed_out").asBoolean()
        || !response.path("_shards").path("failed").isIntegralNumber()
        || response.path("_shards").path("failed").asInt() != 0
        || !response.path("hits").path("hits").isArray()) fail("搜索超时、分片失败或响应结构不完整");
    JsonNode total = response.path("hits").path("total");
    if (!total.isObject() || !total.path("value").isIntegralNumber()
        || total.path("value").asLong() < 0 || !"eq".equals(total.path("relation").asText())) {
      fail("搜索总数不是完整精确结果");
    }
    for (JsonNode hit : response.path("hits").path("hits")) {
      if (!hit.path("_source").isObject() || !hit.path("_id").isTextual()) fail("搜索命中缺少必要字段");
    }
    return response.path("hits");
  }

  public static void bulk(JsonNode response, int expected) {
    if (response == null || !response.path("errors").isBoolean()
        || !response.path("items").isArray() || response.path("items").size() != expected) {
      fail("Bulk 响应缺少逐项执行结果");
    }
    int failures = 0;
    for (JsonNode item : response.path("items")) {
      if (!item.isObject() || item.size() != 1) fail("Bulk item 结构非法");
      var field = item.fields().next();
      JsonNode result = field.getValue();
      if (!java.util.Set.of("index", "create", "delete", "update").contains(field.getKey())
          || !result.path("status").isIntegralNumber() || !result.path("_id").isTextual()) fail("Bulk item 缺少状态或标识");
      int status = result.path("status").asInt();
      // 重放删除不存在的文档是幂等成功，真实 ES 返回 delete/404/result=not_found。
      boolean missingDelete = field.getKey().equals("delete") && status == 404
          && "not_found".equals(result.path("result").asText()) && !result.hasNonNull("error");
      if (!missingDelete && (status < 200 || status >= 300 || result.hasNonNull("error"))) failures++;
    }
    if (failures > 0) throw new SearchBulkException(failures, expected, "逐项写入失败");
    if (response.path("errors").asBoolean()) fail("Bulk errors 与逐项状态不一致");
  }

  private static void fail(String reason) { throw new SearchUnavailableException(reason); }
}
