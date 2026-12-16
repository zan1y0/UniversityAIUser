package com.kaoyan.ai.service.search;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.model.search.dto.GlobalSearchPage;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.model.search.query.GlobalSearchRequest;

public interface GlobalSearchService {
  GlobalSearchPage search(String user,GlobalSearchRequest request);
  ObjectNode detail(SearchBizType type,String id,String source,String parentId,int page);
  void close(String user,String keyword,java.util.List<SearchBizType> types,int pageSize,String cursor);
}
