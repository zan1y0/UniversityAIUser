/**
 * 文件说明：院校专业搜索索引增量同步，消费数据库 outbox 并以数据库当前状态幂等 upsert/delete。
 */
package com.kaoyan.ai.service.program;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.Jsons;
import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchDocument;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway.ProgramDocument;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    ProgramSearchGateway gateway = gateways.getIfAvailable();
    if (gateway == null) return;
    for (int round = 0; round < MAX_ROUNDS; round++) {
      Integer processed = drainOnce(gateway);
      if (processed == null || processed < props.getSync().getBatchSize()) return;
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
                    props.getSync().getBatchSize());
            if (rows.isEmpty()) return 0;
            LinkedHashMap<Long, Integer> attempts = new LinkedHashMap<>();
            LinkedHashMap<String, Long> latest = new LinkedHashMap<>();
            for (Map<String, Object> row : rows) {
              long eventId = ((Number) row.get("id")).longValue();
              String programId = String.valueOf(row.get("program_id"));
              attempts.put(eventId, ((Number) row.get("attempts")).intValue());
              latest.put(programId, eventId);
            }
            Map<String, String> current = currentPublicPayloads(latest.keySet());
            List<ProgramDocument> upserts = new ArrayList<>();
            List<String> deletes = new ArrayList<>();
            for (String programId : latest.keySet()) {
              String payload = current.get(programId);
              if (payload == null) {
                deletes.add(programId);
              } else {
                JsonNode program = Jsons.parse(payload);
                upserts.add(
                    new ProgramDocument(programId, ProgramSearchDocument.build(programId, program)));
              }
            }
            try {
              gateway.bulk(props.getIndexAlias(), upserts, deletes);
            } catch (RuntimeException e) {
              markFailed(attempts, e);
              log.warn("院校专业索引同步批次失败，已退避重试：{}", e.getMessage());
              return 0;
            }
            markDone(new ArrayList<>(attempts.keySet()));
            return rows.size();
          });
    } catch (RuntimeException e) {
      log.warn("院校专业索引同步暂不可用：{}", e.getMessage());
      return 0;
    }
  }

  private Map<String, String> currentPublicPayloads(Iterable<String> ids) { // 批量读取专业当前的公开数据，避免使用过期事件载荷。
    List<String> list = new ArrayList<>();
    for (String id : ids) list.add(id);
    if (list.isEmpty()) return Map.of();
    String placeholders = String.join(",", java.util.Collections.nCopies(list.size(), "?"));
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "SELECT id, payload FROM programs WHERE owner_id = 'public' AND id IN ("
                + placeholders
                + ")",
            list.toArray());
    Map<String, String> out = new LinkedHashMap<>();
    for (Map<String, Object> row : rows) {
      out.put(String.valueOf(row.get("id")), String.valueOf(row.get("payload")));
    }
    return out;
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
