/**
 * 文件说明：本地特征聚合兜底，未部署 Flink 时按同一口径定时计算特征快照，写入特征表供接口查询。
 */
package com.kaoyan.ai.service.behavior;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 本地特征聚合器：定时遍历用户，用 BehaviorMetrics 计算快照并写入 behavior_features。
 * <p>启用条件：app.analytics.feature.engine 为 local 或未配置；生产部署 Flink 后改为 flink。</p>
 */
@Component
@ConditionalOnProperty(name = "app.analytics.feature.engine", havingValue = "local",
    matchIfMissing = true)
public class BehaviorFeatureAggregator {
  private final RecordRepository db;

  public BehaviorFeatureAggregator(RecordRepository db) { // 初始化BehaviorFeatureAggregator，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 按固定间隔刷新全部用户的行为特征。
   */
  @Scheduled(
      fixedDelayString = "${app.analytics.feature.interval-ms:60000}",
      initialDelayString = "${app.analytics.feature.initial-delay-ms:30000}")
  public void refresh() { // 按固定间隔刷新全部用户的行为特征。
    for (String uid : db.userIds()) {
      List<ObjectNode> events = db.list("behavior_events", uid);
      if (events.isEmpty()) continue;
      ObjectNode snapshot = BehaviorMetrics.snapshot(events, uid);
      upsert(uid + ":7d", uid, snapshot);
      ObjectNode realtime = snapshot.deepCopy();
      realtime.put("window", "realtime");
      upsert(uid + ":realtime", uid, realtime);
    }
  }

  private void upsert(String id, String owner, ObjectNode payload) { // 汇总并新增或更新用户行为特征快照。
    if (db.find("behavior_features", id, owner).isPresent())
      db.replace("behavior_features", id, owner, payload);
    else db.create("behavior_features", id, owner, payload);
  }
}
