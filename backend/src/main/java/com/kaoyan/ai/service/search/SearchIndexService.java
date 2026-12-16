package com.kaoyan.ai.service.search;

import com.fasterxml.jackson.databind.node.ObjectNode;

public interface SearchIndexService {
  int relay();
  int replay(long id);
  int reconcile();
  ObjectNode rebuild();
  ObjectNode status();
  void recover();
}
