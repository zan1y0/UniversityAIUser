package com.kaoyan.ai.task.search;

import com.kaoyan.ai.service.search.SearchIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
/*
* 后端定时读取待同步事件
* 这个任务运行在 Spring Boot 进程中，默认每轮处理结束后，间隔约1秒再检查一次。
实际处理在：
com.kaoyan.ai.service.search.impl.
* [SearchIndexServiceImpl.java (line 38)]
* */
@Component
public class GlobalSearchSyncTask {
  private static final Logger log=LoggerFactory.getLogger(GlobalSearchSyncTask.class);
  private final SearchIndexService service;
  public GlobalSearchSyncTask(SearchIndexService service) {this.service=service;}
  @Scheduled(fixedDelayString="${app.global-search.sync-interval-ms:1000}")
  public void relay() {try {service.relay();} catch(RuntimeException error) {log.warn("全局同步暂不可用：{}",error.getMessage());}}
  @Scheduled(fixedDelayString="${app.global-search.recovery-interval-ms:30000}")
  public void recover() {try {service.recover();} catch(RuntimeException error) {log.warn("恢复全局搜索状态失败：{}",error.getMessage());}}
  @Scheduled(fixedDelayString="${app.global-search.reconcile-interval-ms:21600000}",initialDelayString="${app.global-search.reconcile-initial-delay-ms:600000}")
  public void reconcile() {try {service.reconcile();} catch(RuntimeException error) {log.error("GLOBAL_SEARCH_RECONCILE_FAILED {}",error.getMessage());}}
}
