package com.kaoyan.ai.model.search.dto;

import java.util.List;

public record GlobalSearchPage(List<SearchItemDTO> items, long total, boolean hasMore, String nextCursor) {}
