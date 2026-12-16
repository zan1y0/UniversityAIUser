/**
 * 文件说明：院校专业搜索索引增量同步，消费数据库 outbox 并以数据库当前状态幂等 upsert/delete。
 */
package com.kaoyan.ai.task.catalog;

import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway.ProgramDocument;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 增量同步 worker。事件只携带 program_id，处理时重新读取数据库当前公开状态，旧事件不会覆盖新内容。
 */
@Component
@ConditionalOnProperty(name = "app.elasticsearch.sync.enabled", havingValue = "true")
public class ProgramSearchOutboxWorker {
  private static final Logger log = LoggerFactory.getLogger(ProgramSearchOutboxWorker.class);
  private static final int MAX_ROUNDS = 10;
  private static final int MAX_ATTEMPTS = 10;

  private final JdbcTemplate jdbc;
  private final ElasticsearchProperties props;
  private final ObjectProvider<ProgramSearchGateway> gateways;
  private final TransactionTemplate transactions;

  public ProgramSearchOutboxWorker(
      JdbcTemplate jdbc,
      ElasticsearchProperties props,
      ObjectProvider<ProgramSearchGateway> gateways,
      TransactionTemplate transactions) { // 初始化ProgramSearchOutboxWorker，保存依赖或初始数据。
    this.jdbc = jdbc;
    this.props = props;
    this.gateways = gateways;
    this.transactions = transactions;
  }

  /** 定时补发；只有同步开关和 ES 开关同时打开才实际访问 Elasticsearch。 */
  @Scheduled(fixedDelayString = "${app.elasticsearch.sync.interval-ms:1000}")
  public void relay() { // 定时补发。
    if (!props.isEnabled() || !props.getSync().isEnabled()) return;
    Integer maintenance=jdbc.queryForObject("SELECT maintenance FROM program_search_sync_state WHERE id=1",Integer.class);
    if(maintenance==null || maintenance!=0) return;
    ProgramSearchGateway gateway = gateways.getIfAvailable();
    if (gateway == null || !gateway.ready()) return;
    for (int round = 0; round < MAX_ROUNDS * Math.max(1, Math.min(props.getSync().getBatchSize(), 100)); round++) {
      Integer processed = drainOnce(gateway);
      if (processed == null || processed == 0) return;
    }
  }

  private Integer drainOnce(ProgramSearchGateway gateway) { // 在事务中处理一批待同步专业变更，批量更新搜索索引。
    try {
      return transactions.execute(
          status -> {
            List<Map<String, Object>> rows =
                jdbc.queryForList(
                    "SELECT o.id, o.program_id, o.attempts FROM program_search_outbox o "
                        + "JOIN program_search_sync_state s ON s.id = 1 "
                        + "WHERE o.status = 'PENDING' AND o.next_attempt_at <= CURRENT_TIMESTAMP(3) "
                        + "AND s.maintenance = 0 ORDER BY o.id LIMIT ? FOR UPDATE",
                    1); // 每个事件独立事务。
            if (rows.isEmpty()) return 0;
            for (Map<String, Object> row : rows) {
              long eventId = ((Number) row.get("id")).longValue();
              String programId = row.get("program_id").toString();
              try {
                var document = com.kaoyan.ai.infrastructure.search.ProgramSearchSource.current(jdbc, programId);
                gateway.bulk(props.getIndexAlias(), document == null ? List.of()
                    : List.of(new ProgramDocument(programId, document)), document == null ? List.of(programId) : List.of());
                markDone(List.of(eventId));
              } catch (RuntimeException error) {
                markFailed(Map.of(eventId, ((Number) row.get("attempts")).intValue()), error);
                log.warn("搜索同步事件失败：id={}，{}", eventId, error.getMessage());
              }
            }
            return rows.size();
          });
    } catch (RuntimeException e) {
      log.warn("院校专业索引同步暂不可用：{}", e.getMessage());
      return 0;
    }
  }

  private void markDone(List<Long> eventIds) { // 将已成功同步的专业变更事件标记为完成。
    String placeholders = String.join(",", java.util.Collections.nCopies(eventIds.size(), "?"));
    jdbc.update(
        "UPDATE program_search_outbox SET status = 'DONE', last_error = NULL WHERE id IN ("
            + placeholders
            + ")",
        eventIds.toArray());
  }

  /** 单条事件独立退避，达到上限后标记 FAILED，保留 last_error 供排查。 */
  private void markFailed(Map<Long, Integer> attempts, RuntimeException error) { // 单条事件独立退避，达到上限后标记 FAILED，保留 last_error 供排查。
    String message =
        error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    if (message.length() > 480) message = message.substring(0, 480);
    for (Map.Entry<Long, Integer> entry : attempts.entrySet()) {
      int nextAttempt = entry.getValue() + 1;
      if (nextAttempt >= MAX_ATTEMPTS) {
        log.error("SEARCH_SYNC_FAILED eventId={} attempts={} reason={}，需人工确认后重放", entry.getKey(), nextAttempt, message);
        jdbc.update(
            "UPDATE program_search_outbox SET status = 'FAILED', attempts = ?, last_error = ? "
                + "WHERE id = ?",
            nextAttempt,
            message,
            entry.getKey());
        continue;
      }
      long delay = Math.min(60L, 1L << Math.min(nextAttempt, 6));
      // 使用数据库时间计算退避，避免应用与数据库时区不一致导致重试立即触发或延迟数小时。
      jdbc.update(
          "UPDATE program_search_outbox SET attempts = ?, "
              + "next_attempt_at = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3)), last_error = ? "
              + "WHERE id = ?",
          nextAttempt,
          delay,
          message,
          entry.getKey());
    }
  }

  /** 管理端显式重放，不自动吞掉永久性坏数据告警。 */
  public int replay(long id) {
    return jdbc.update("UPDATE program_search_outbox SET status='PENDING', attempts=0, next_attempt_at=CURRENT_TIMESTAMP(3), last_error=NULL WHERE id=? AND status='FAILED'", id);
  }

  /** 删除七天前已完成事件，避免 outbox 无限增长；失败不影响同步。 */
  @Scheduled(fixedDelayString = "${app.elasticsearch.sync.cleanup-interval-ms:600000}")
  public void cleanup() { // 删除七天前已完成事件，避免 outbox 无限增长。
    try {
      jdbc.update(
          "DELETE FROM program_search_outbox WHERE status = 'DONE' "
              + "AND created_at < DATE_SUB(CURRENT_TIMESTAMP(3), INTERVAL 7 DAY) LIMIT 1000");
    } catch (RuntimeException e) {
      log.debug("清理院校专业同步事件失败：{}", e.getMessage());
    }
  }
}
