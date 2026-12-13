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

  public boolean isEnabled() { // 读取启用状态。
    return enabled;
  }

  public void setEnabled(boolean enabled) { // 设置启用状态。
    this.enabled = enabled;
  }

  public String getUrl() { // 读取Elasticsearch 服务地址。
    return url;
  }

  public void setUrl(String url) { // 设置Elasticsearch 服务地址。
    this.url = url;
  }

  public String getUsername() { // 读取认证用户名。
    return username;
  }

  public void setUsername(String username) { // 设置认证用户名。
    this.username = username;
  }

  public String getPassword() { // 读取认证密码。
    return password;
  }

  public void setPassword(String password) { // 设置认证密码。
    this.password = password;
  }

  public String getCaCert() { // 读取CA 证书路径。
    return caCert;
  }

  public void setCaCert(String caCert) { // 设置CA 证书路径。
    this.caCert = caCert;
  }

  public String getIndexAlias() { // 读取搜索索引别名。
    return indexAlias;
  }

  public void setIndexAlias(String indexAlias) { // 设置搜索索引别名。
    this.indexAlias = indexAlias;
  }

  public String getIndexPrefix() { // 读取新建索引名称前缀。
    return indexPrefix;
  }

  public void setIndexPrefix(String indexPrefix) { // 设置新建索引名称前缀。
    this.indexPrefix = indexPrefix;
  }

  public int getConnectTimeoutMs() { // 读取连接超时毫秒数。
    return connectTimeoutMs;
  }

  public void setConnectTimeoutMs(int connectTimeoutMs) { // 设置连接超时毫秒数。
    this.connectTimeoutMs = connectTimeoutMs;
  }

  public int getRequestTimeoutMs() { // 读取请求超时毫秒数。
    return requestTimeoutMs;
  }

  public void setRequestTimeoutMs(int requestTimeoutMs) { // 设置请求超时毫秒数。
    this.requestTimeoutMs = requestTimeoutMs;
  }

  public int getBulkTimeoutMs() { // 读取批量操作超时毫秒数。
    return bulkTimeoutMs;
  }

  public void setBulkTimeoutMs(int bulkTimeoutMs) { // 设置批量操作超时毫秒数。
    this.bulkTimeoutMs = bulkTimeoutMs;
  }

  public int getBulkBatchSize() { // 读取批量索引操作的批次大小。
    return bulkBatchSize;
  }

  public void setBulkBatchSize(int bulkBatchSize) { // 设置批量索引操作的批次大小。
    this.bulkBatchSize = bulkBatchSize;
  }

  public int getMaxResultWindow() { // 读取最大分页查询窗口。
    return maxResultWindow;
  }

  public void setMaxResultWindow(int maxResultWindow) { // 设置最大分页查询窗口。
    this.maxResultWindow = maxResultWindow;
  }

  public Sync getSync() { // 读取搜索同步配置。
    return sync;
  }

  public void setSync(Sync sync) { // 设置搜索同步配置。
    this.sync = sync;
  }

  public boolean isRebuildOnStartup() { // 读取启动时重建索引的开关。
    return rebuildOnStartup;
  }

  public void setRebuildOnStartup(boolean rebuildOnStartup) { // 设置启动时重建索引的开关。
    this.rebuildOnStartup = rebuildOnStartup;
  }

  public boolean isRebuildExit() { // 读取重建完成后退出应用的开关。
    return rebuildExit;
  }

  public void setRebuildExit(boolean rebuildExit) { // 设置重建完成后退出应用的开关。
    this.rebuildExit = rebuildExit;
  }

  /**
   * 增量同步配置，必须与 application.yml 的 app.elasticsearch.sync.* 层级保持一致。
   */
  public static class Sync {
    private boolean enabled;
    private long intervalMs = 1000;
    private int batchSize = 200;

    public boolean isEnabled() { // 读取启用状态。
      return enabled;
    }

    public void setEnabled(boolean enabled) { // 设置启用状态。
      this.enabled = enabled;
    }

    public long getIntervalMs() { // 读取同步任务间隔毫秒数。
      return intervalMs;
    }

    public void setIntervalMs(long intervalMs) { // 设置同步任务间隔毫秒数。
      this.intervalMs = intervalMs;
    }

    public int getBatchSize() { // 读取每批处理数量。
      return batchSize;
    }

    public void setBatchSize(int batchSize) { // 设置每批处理数量。
      this.batchSize = batchSize;
    }
  }
}
