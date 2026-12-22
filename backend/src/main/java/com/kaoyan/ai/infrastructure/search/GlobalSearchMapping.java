package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import java.util.List;
//配置分词器
public final class GlobalSearchMapping {
  private GlobalSearchMapping() {}
  public static ObjectNode build() {
    var root = Jsons.obj("settings", Jsons.obj("number_of_shards", 1, "number_of_replicas", 0));
    var mapping = root.putObject("mappings");
    mapping.put("dynamic", "strict");
    var fields = mapping.putObject("properties");
    for (String name : List.of("id", "bizType", "bizId", "parentId", "sourceTable", "tags", "programCode", "status", "visibility", "ownerId"))
      fields.putObject(name).put("type", "keyword");
    for (String name : List.of("title", "summary", "content", "keywords")) {
      var text = fields.putObject(name).put("type", "text").put("analyzer", "cjk");
      if (name.equals("title")) text.putObject("fields").putObject("keyword").put("type", "keyword").put("ignore_above", 1024);
    }
    fields.putObject("updatedAt").put("type", "date").put("format", "strict_date_optional_time||epoch_millis");
    return root;
  }
}
