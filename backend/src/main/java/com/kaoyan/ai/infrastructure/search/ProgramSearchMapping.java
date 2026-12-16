/**
 * 文件说明：院校专业搜索索引 mapping，使用内置 cjk 分词并显式声明可检索字段与原始文档。
 */
package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;

/**
 * 索引 mapping 的唯一来源。检索字段使用 cjk，筛选与排序字段使用 keyword/数值，原始 program 不参与索引。
 */
public final class ProgramSearchMapping {
  private ProgramSearchMapping() { // 限制工具类实例化。
  }

  /** 构建索引创建请求体。 */
  public static ObjectNode build() { // 构建索引创建请求体。
    ObjectNode root = Jsons.MAPPER.createObjectNode();
    ObjectNode settings = root.putObject("settings");
    settings.put("number_of_shards", 1);
    settings.put("number_of_replicas", 0);

    ObjectNode mappings = root.putObject("mappings");
    mappings.put("dynamic", false);
    ObjectNode properties = mappings.putObject("properties");
    properties.set("schoolName", textWithKeyword());
    properties.set("programName", textWithKeyword());
    properties.set("major", textWithKeyword());
    properties.set("college", textWithKeyword());
    properties.set("researchDirection", textWithKeyword());
    properties.set("searchAliases", textWithKeyword());
    properties.set("programCode", keyword(256));
    properties.set("programId", keyword(128));
    properties.set("snapshotId", keyword(128));
    properties.set("region", keyword(100));
    properties.set("difficulty", keyword(32));
    properties.putObject("year").put("type", "integer");
    properties.putObject("enrollment").put("type", "integer");
    properties.putObject("scoreLine").put("type", "double");
    properties.putObject("admissionRatio").put("type", "double");
    properties.putObject("sources").put("type", "object").put("enabled", false);
    properties.putObject("program").put("type", "object").put("enabled", false);
    return root;
  }

  private static ObjectNode textWithKeyword() { // 创建同时支持全文检索和精确匹配的文本字段映射。
    ObjectNode field = Jsons.MAPPER.createObjectNode();
    field.put("type", "text");
    field.put("analyzer", "cjk");
    field.putObject("fields").set("keyword", keyword(512));
    return field;
  }

  private static ObjectNode keyword(int ignoreAbove) { // 创建用于精确匹配的关键字字段映射。
    ObjectNode field = Jsons.MAPPER.createObjectNode();
    field.put("type", "keyword");
    field.put("ignore_above", ignoreAbove);
    return field;
  }
}
