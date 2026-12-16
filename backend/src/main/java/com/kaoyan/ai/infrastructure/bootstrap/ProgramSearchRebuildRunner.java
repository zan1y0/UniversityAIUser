/**
 * 文件说明：可选的启动时索引重建入口，供命令行运维显式触发并在完成后退出。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import com.kaoyan.ai.service.catalog.ProgramSearchRebuildService;

import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 仅当 app.elasticsearch.rebuild-on-startup=true 时执行一次重建，默认关闭，避免误重建线上索引。
 */
@Component
@ConditionalOnProperty(name = "app.elasticsearch.rebuild-on-startup", havingValue = "true")
public class ProgramSearchRebuildRunner implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(ProgramSearchRebuildRunner.class);

  private final ObjectProvider<ProgramSearchRebuildService> rebuilds;
  private final ElasticsearchProperties props;

  public ProgramSearchRebuildRunner(
      ObjectProvider<ProgramSearchRebuildService> rebuilds, ElasticsearchProperties props) { // 初始化ProgramSearchRebuildRunner，保存依赖或初始数据。
    this.rebuilds = rebuilds;
    this.props = props;
  }

  @Override
  public void run(ApplicationArguments args) { // 按启动配置执行院校专业搜索索引重建。
    ProgramSearchRebuildService service = rebuilds.getIfAvailable();
    if (service == null) {
      log.error("索引重建已请求，但 Elasticsearch 未启用");
      if (props.isRebuildExit()) System.exit(1);
      return;
    }
    try {
      ProgramSearchRebuildService.RebuildResult result = service.rebuild();
      log.info(
          "启动重建成功：index={}，documents={}，total={}，durationMs={}",
          result.index(),
          result.indexed(),
          result.total(),
          result.durationMs());
      if (props.isRebuildExit()) System.exit(0);
    } catch (RuntimeException e) {
      log.error("启动重建失败：{}", e.getMessage());
      if (props.isRebuildExit()) System.exit(1);
    }
  }
}
