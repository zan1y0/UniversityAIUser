package com.kaoyan.ai.infrastructure.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix="app.global-search")
public class GlobalSearchProperties {
  private boolean enabled;
  private boolean syncEnabled;
  private String indexAlias = "university_global_search";
  public boolean isEnabled() { return enabled; }
  public void setEnabled(boolean value) { enabled = value; }
  public boolean isSyncEnabled() { return syncEnabled; }
  public void setSyncEnabled(boolean value) { syncEnabled = value; }
  public String getIndexAlias() { return indexAlias; }
  public void setIndexAlias(String value) {
    if (value == null || !value.matches("[a-z0-9][a-z0-9_-]{0,120}")) throw new IllegalArgumentException("非法全局索引别名");
    indexAlias = value;
  }
}
