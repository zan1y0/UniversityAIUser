package com.kaoyan.ai.model.search.query;

import com.kaoyan.ai.model.search.enums.SearchBizType;
import java.util.List;

public record GlobalSearchRequest(String keyword, List<SearchBizType> types, Integer pageSize, String cursor) {}
