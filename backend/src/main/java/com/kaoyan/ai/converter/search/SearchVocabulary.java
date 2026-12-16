package com.kaoyan.ai.converter.search;

import java.util.LinkedHashMap;
import java.util.Map;

/** 保留 CJK，扩展经过业务样本测试的少量确定性别名。 */
public final class SearchVocabulary {
  private static final Map<String, String> ALIASES = new LinkedHashMap<>();
  static {
    ALIASES.put("北京大学", "北大"); ALIASES.put("清华大学", "清华");
    ALIASES.put("中国人民大学", "人大"); ALIASES.put("计算机科学与技术", "计科");
    ALIASES.put("人工智能", "AI");
  }
  private SearchVocabulary() {}
  public static Map<String, String> aliases() { return Map.copyOf(ALIASES); }
  public static String expand(String text) {
    StringBuilder result = new StringBuilder();
    ALIASES.forEach((name, alias) -> { if (text.contains(name)) result.append(' ').append(alias); });
    return result.toString().strip();
  }
}
