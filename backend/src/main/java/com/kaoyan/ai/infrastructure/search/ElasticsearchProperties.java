/**
 * 文件说明：院校专业全文搜索的 Elasticsearch 连接、索引与同步配置，凭据由本地属性文件注入。
 */
package com.kaoyan.ai.infrastructure.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 全文搜索运行配置。默认关闭，关闭时关键词请求返回依赖不可用，原数据库查询不受影响。
 */
@Component
@ConfigurationProperties(prefix = "app.elasticsearch")
public class ElasticsearchProperties {
  private boolean enabled;
  private String url = "https://127.0.0.1:9200";
  private String username = "elastic";
  private String password = "";
  private String caCert = "";
  private String indexAlias = "program-search";
  private String indexPrefix = "program-search-v";
  private int connectTimeoutMs = 2000;
  private int requestTimeoutMs = 3000;
  private int bulkTimeoutMs = 60000;
  private int bulkBatchSize = 500;
  private int maxResultWindow = 10000;
  private Sync sync = new Sync();
  private boolean rebuildOnStartup;
  private boolean rebuildExit;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public String getUrl() {
    return url;
  }

  public void setUrl(String url) {
    this.url = url;
  }

  public String getUsername() {
    return username;
  }

  public void setUsername(String username) {
    this.username = username;
  }

  public String getPassword() {
    return password;
  }

  public void setPassword(String password) {
    this.password = password;
  }

  public String getCaCert() {
    return caCert;
  }

  public void setCaCert(String caCert) {
    this.caCert = caCert;
  }

  public String getIndexAlias() {
    return indexAlias;
  }

  public void setIndexAlias(String indexAlias) {
    this.indexAlias = indexAlias;
  }

  public String getIndexPrefix() {
    return indexPrefix;
  }

  public void setIndexPrefix(String indexPrefix) {
    this.indexPrefix = indexPrefix;
  }

  public int getConnectTimeoutMs() {
    return connectTimeoutMs;
  }

  public void setConnectTimeoutMs(int connectTimeoutMs) {
    this.connectTimeoutMs = connectTimeoutMs;
  }

  public int getRequestTimeoutMs() {
    return requestTimeoutMs;
  }

  public void setRequestTimeoutMs(int requestTimeoutMs) {
    this.requestTimeoutMs = requestTimeoutMs;
  }

  public int getBulkTimeoutMs() {
    return bulkTimeoutMs;
  }

  public void setBulkTimeoutMs(int bulkTimeoutMs) {
    this.bulkTimeoutMs = bulkTimeoutMs;
  }

  public int getBulkBatchSize() {
    return bulkBatchSize;
  }

  public void setBulkBatchSize(int bulkBatchSize) {
    this.bulkBatchSize = bulkBatchSize;
  }

  public int getMaxResultWindow() {
    return maxResultWindow;
  }

  public void setMaxResultWindow(int maxResultWindow) {
    this.maxResultWindow = maxResultWindow;
  }

  public Sync getSync() {
    return sync;
  }

  public void setSync(Sync sync) {
    this.sync = sync;
  }

  public boolean isRebuildOnStartup() {
    return rebuildOnStartup;
  }

  public void setRebuildOnStartup(boolean rebuildOnStartup) {
    this.rebuildOnStartup = rebuildOnStartup;
  }

  public boolean isRebuildExit() {
    return rebuildExit;
  }

  public void setRebuildExit(boolean rebuildExit) {
    this.rebuildExit = rebuildExit;
  }

  /**
   * 增量同步配置，必须与 application.yml 的 app.elasticsearch.sync.* 层级保持一致。
   */
  public static class Sync {
    private boolean enabled;
    private long intervalMs = 1000;
    private int batchSize = 200;

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }

    public long getIntervalMs() {
      return intervalMs;
    }

    public void setIntervalMs(long intervalMs) {
      this.intervalMs = intervalMs;
    }

    public int getBatchSize() {
      return batchSize;
    }

    public void setBatchSize(int batchSize) {
      this.batchSize = batchSize;
    }
  }
}
