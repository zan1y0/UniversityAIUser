package com.kaoyan.ai.model.search.dto;

import com.kaoyan.ai.model.search.enums.SearchBizType;
import java.util.List;
import java.util.Map;

public record SearchItemDTO(String id, SearchBizType bizType, String bizId, String parentId,
    String sourceTable, String title, String summary, List<String> tags, Map<String, List<String>> highlight) {}
