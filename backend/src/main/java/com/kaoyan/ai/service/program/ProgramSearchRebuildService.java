/**
 * 文件说明：院校专业索引全量重建，分批读取公开数据、Bulk 校验、原子切换别名，失败保留旧索引。
 */
package com.kaoyan.ai.service.program;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.Jsons;
import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchDocument;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway.ProgramDocument;
import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 全量重建：写入新索引 → 刷新并核对计数 → 原子切换读别名。失败删除新索引，不替换线上别名。
 */
@Service
@ConditionalOnProperty(name = "app.elasticsearch.enabled", havingValue = "true")
public class ProgramSearchRebuildService {
  private static final Logger log = LoggerFactory.getLogger(ProgramSearchRebuildService.class);
  private static final String LOCK_NAME = "program_search_rebuild";
  private static final DateTimeFormatter INDEX_TIME =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

  private final JdbcTemplate jdbc;
  private final DataSource dataSource;
  private final ElasticsearchProperties props;
  private final ObjectProvider<ProgramSearchGateway> gateways;

  public ProgramSearchRebuildService(
      JdbcTemplate jdbc,
      DataSource dataSource,
      ElasticsearchProperties props,
      ObjectProvider<ProgramSearchGateway> gateways) { // 初始化ProgramSearchRebuildService，保存依赖或初始数据。
    this.jdbc = jdbc;
    this.dataSource = dataSource;
    this.props = props;
    this.gateways = gateways;
  }

  /**
   * 启动时清理上次进程中断遗留的 maintenance=1。只有当前没有任何实例持有重建锁时才允许清理，
   * 避免把另一实例正在执行的重建误判为中断。
   */
  @PostConstruct
  public void recoverStaleMaintenance() { // 启动时清理上次进程中断遗留的 maintenance=1。
    try (Connection connection = dataSource.getConnection()) {
      if (!acquireLock(connection)) {
        log.info("检测到正在运行的重建任务，保留 maintenance 标记");
        return;
      }
      try {
        Integer maintenance =
            jdbc.queryForObject(
                "SELECT maintenance FROM program_search_sync_state WHERE id = 1", Integer.class);
        if (maintenance != null && maintenance == 1) {
          jdbc.update("UPDATE program_search_sync_state SET maintenance = 0 WHERE id = 1");
          log.warn("检测到上次重建中断遗留的 maintenance=1，已恢复为 0");
        }
      } finally {
        releaseLock(connection);
      }
    } catch (Exception e) {
      // 恢复失败不阻塞应用启动；重建锁仍可避免并发重建。
      log.warn("清理遗留重建状态失败：{}", e.getMessage());
    }
  }

  /**
   * 执行一次全量重建。可重复执行，每次生成新索引，成功后才切换读别名。
   *
   * @return 重建结果
   */
  public RebuildResult rebuild() { // 执行一次全量重建。
    ProgramSearchGateway gateway = gateways.getIfAvailable();
    if (gateway == null) throw new IllegalStateException("Elasticsearch 未启用");
    if (!gateway.clusterReady()) throw new IllegalStateException("Elasticsearch 集群不可用");

    try (Connection lockConnection = dataSource.getConnection()) {
      if (!acquireLock(lockConnection)) throw new IllegalStateException("已有重建任务在运行");
      RuntimeException primary = null;
      try {
        return rebuildLocked(gateway);
      } catch (RuntimeException e) {
        primary = e;
        throw e;
      } finally {
        RuntimeException cleanupFailure = null;
        try {
          setMaintenance(0);
        } catch (RuntimeException e) {
          cleanupFailure = e;
          log.warn("重建结束后恢复 maintenance=0 失败：{}", e.getMessage());
        }
        releaseLock(lockConnection);
        if (cleanupFailure != null) {
          if (primary != null) primary.addSuppressed(cleanupFailure);
          else throw cleanupFailure;
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("无法获取重建锁所需的数据库连接", e);
    }
  }

  private RebuildResult rebuildLocked(ProgramSearchGateway gateway) { // 持锁重建专业索引，校验文档数量后切换别名并清理资源。
    String index = newIndexName();
    boolean created = false;
    boolean swapped = false;
    boolean aliasUncertain = false;
    long indexed = 0;
    Instant started = Instant.now();
    try {
      setMaintenance(1);
      gateway.createIndex(index);
      created = true;
      String cursor = "";
      int batch = Math.max(50, props.getBulkBatchSize());
      while (true) {
        List<Map<String, Object>> rows =
            jdbc.queryForList(
                "SELECT id, payload FROM programs WHERE owner_id = 'public' AND id > ? "
                    + "ORDER BY id LIMIT ?",
                cursor,
                batch);
        if (rows.isEmpty()) break;
        List<ProgramDocument> documents = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
          String id = String.valueOf(row.get("id"));
          JsonNode payload = Jsons.parse(String.valueOf(row.get("payload")));
          documents.add(new ProgramDocument(id, ProgramSearchDocument.build(id, payload)));
          cursor = id;
        }
        gateway.bulk(index, documents, List.of());
        indexed += documents.size();
        if (rows.size() < batch) break;
      }
      gateway.refresh(index);
      long expected =
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM programs WHERE owner_id = 'public' AND id <= ?",
              Long.class,
              cursor);
      long actual = gateway.count(index);
      if (expected != actual) {
        throw new IllegalStateException("重建计数不一致，数据库=" + expected + "，索引=" + actual);
      }
      try {
        gateway.swapAlias(props.getIndexAlias(), index);
        swapped = true;
      } catch (RuntimeException swapError) {
        // 服务端可能已经提交切换但客户端超时；先查别名，不能盲目当失败。
        AliasState state = aliasState(gateway, index);
        if (state == AliasState.POINTS_TO) {
          swapped = true;
          log.warn("别名切换响应异常，但别名已指向新索引，按成功处理：{}", swapError.getMessage());
        } else if (state == AliasState.UNKNOWN) {
          aliasUncertain = true;
          throw new IllegalStateException("别名切换结果未知，保留新索引待人工确认", swapError);
        } else {
          throw swapError;
        }
      }
      long ms = Duration.between(started, Instant.now()).toMillis();
      log.info("院校专业索引重建完成：index={}，documents={}，耗时={}ms", index, actual, ms);
      return new RebuildResult(index, indexed, actual, ms);
    } catch (RuntimeException e) {
      log.error("院校专业索引重建失败，保留原读别名：index={}，{}", index, e.getMessage());
      if (created && !swapped && !aliasUncertain) {
        AliasState state = aliasState(gateway, index);
        if (state == AliasState.POINTS_TO) {
          log.warn("新索引 {} 已被读别名引用，跳过失败清理", index);
        } else if (state == AliasState.NOT_POINTS_TO) {
          try {
            gateway.deleteIndex(index);
          } catch (RuntimeException cleanup) {
            log.warn("清理失败的新索引 {} 时出错：{}", index, cleanup.getMessage());
          }
        } else {
          log.error("无法确认别名状态，保留新索引 {} 供人工处理", index);
        }
      }
      throw e;
    }
  }

  private String newIndexName() { // 生成包含时间和随机后缀的唯一专业索引名称。
    String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    String timestamp =
        LocalDateTime.now(ZoneId.of("Asia/Shanghai")).format(INDEX_TIME);
    return props.getIndexPrefix() + timestamp + "-" + suffix;
  }

  private AliasState aliasState(ProgramSearchGateway gateway, String index) { // 查询别名是否指向新索引，查询失败时返回未知状态。
    try {
      return gateway.aliasPointsTo(props.getIndexAlias(), index)
          ? AliasState.POINTS_TO
          : AliasState.NOT_POINTS_TO;
    } catch (RuntimeException e) {
      log.warn("查询别名状态失败，按未知处理：{}", e.getMessage());
      return AliasState.UNKNOWN;
    }
  }

  private void setMaintenance(int value) { // 更新搜索同步维护状态以协调索引重建。
    int updated =
        jdbc.update("UPDATE program_search_sync_state SET maintenance = ? WHERE id = 1", value);
    if (updated == 0) throw new IllegalStateException("同步状态表缺少 id=1 记录");
  }

  /** 加锁与释放必须使用同一个 JDBC 会话；调用方负责关闭连接。 */
  private boolean acquireLock(Connection connection) throws SQLException { // 加锁与释放必须使用同一个 JDBC 会话。
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT GET_LOCK(?, 0)")) {
      statement.setString(1, LOCK_NAME);
      try (ResultSet result = statement.executeQuery()) {
        return result.next() && result.getLong(1) == 1L;
      }
    }
  }

  private void releaseLock(Connection connection) { // 使用原 JDBC 连接释放索引重建锁。
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
      statement.setString(1, LOCK_NAME);
      try (ResultSet result = statement.executeQuery()) {
        if (!result.next() || result.getLong(1) != 1L) {
          log.warn("释放重建锁未返回成功，连接关闭后会话锁将自动释放");
        }
      }
    } catch (SQLException e) {
      // 连接关闭会释放会话锁，这里只记录，避免掩盖原始失败。
      log.warn("释放重建锁失败，连接关闭后将由 MySQL 自动释放：{}", e.getMessage());
    }
  }

  private enum AliasState {
    POINTS_TO,
    NOT_POINTS_TO,
    UNKNOWN
  }

  /**
   * 重建结果。
   *
   * @param index 新索引名
   * @param indexed 已写入文档数
   * @param total 切换前核对的总数
   * @param durationMs 耗时毫秒
   */
  public record RebuildResult(String index, long indexed, long total, long durationMs) {}
}
