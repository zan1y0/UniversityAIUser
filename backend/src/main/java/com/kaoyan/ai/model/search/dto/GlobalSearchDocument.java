package com.kaoyan.ai.model.search.dto;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import java.util.List;

/** 类型和源表共同构成文档 ID；不存评分答案、用户会话或任意目标 URL。 */
public record GlobalSearchDocument(String id, SearchBizType bizType, String bizId, String parentId,
    String sourceTable, String title, String summary, String content, String keywords, List<String> tags,
    String programCode, String status, String visibility, String ownerId, String updatedAt) {
  public ObjectNode json() { return Jsons.MAPPER.valueToTree(this); }
}
