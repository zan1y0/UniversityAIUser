/**
 * 文件说明：行为事件回灌工具，把 behavior_events 明细重新投递到交换机，供 Flink 重算历史窗口。
 */
package com.kaoyan.ai.flink;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/**
 * 行为事件回灌：从 behavior_events 明细表读出原始事件 JSON，重新发布到行为交换机。
 *
 * <p>RabbitMQ 消息消费即删、没有 Kafka 那样的位点回放，需要重算历史窗口时只能从明细表回灌。
 * 发布后两条队列各拿一份：`kaoyan.behavior.events` 的消费者会按 `(owner_id, eventId)` 去重后 ack，
 * `kaoyan.behavior.flink` 的 Flink 作业按事件时间重新进入窗口，因此重复回灌是安全的。</p>
 *
 * <p>运行参数（均为可选）：</p>
 * <ul>
 *   <li>{@code --owner=<uuid>} 只回灌某个用户</li>
 *   <li>{@code --since=2026-12-01} 只回灌该日期之后的事件，也可写 ISO 时间</li>
 *   <li>{@code --since-days=7} 只回灌最近 7 天</li>
 *   <li>{@code --limit=5000} 最多回灌多少条</li>
 *   <li>{@code --rate=200} 每秒最多发布多少条，默认 200，避免把队列打爆</li>
 *   <li>{@code --dry-run} 只统计条数，不真正发布</li>
 * </ul>
 */
public final class BehaviorReplayJob {
  private BehaviorReplayJob() {}

  /**
   * 回灌入口。
   *
   * @param args 命令行参数
   * @throws Exception 数据库或消息队列不可用时抛出
   */
  public static void main(String[] args) throws Exception {
    Map<String, String> options = parse(args);
    String jdbcUrl = env("MYSQL_URL",
        "jdbc:mysql://127.0.0.1:3306/kaoyan_ai?characterEncoding=UTF-8&serverTimezone=UTC"
            + "&useSSL=false&allowPublicKeyRetrieval=true");
    String user = env("MYSQL_USER", "dev01");
    String password = env("MYSQL_PASSWORD", "123456");
    String host = env("RABBITMQ_HOST", "127.0.0.1");
    int port = Integer.parseInt(env("RABBITMQ_PORT", "5672"));
    String username = env("RABBITMQ_USERNAME", "guest");
    String rabbitPassword = env("RABBITMQ_PASSWORD", "guest");
    String exchange = env("RABBITMQ_EXCHANGE", "kaoyan.behavior.exchange");
    String routingKey = env("RABBITMQ_ROUTING_KEY", "behavior.event");

    String owner = options.get("owner");
    String sinceText = options.get("since");
    Integer sinceDays = options.containsKey("since-days")
        ? Integer.parseInt(options.get("since-days")) : null;
    int limit = Integer.parseInt(options.getOrDefault("limit", "0"));
    int rate = Math.max(1, Integer.parseInt(options.getOrDefault("rate", "200")));
    boolean dryRun = options.containsKey("dry-run");

    Timestamp since = null;
    if (sinceText != null) since = Timestamp.from(parseInstant(sinceText));
    if (sinceDays != null)
      since = Timestamp.from(Instant.now().minusSeconds(sinceDays * 86400L));

    StringBuilder sql = new StringBuilder("SELECT payload FROM behavior_events WHERE 1=1");
    if (owner != null) sql.append(" AND owner_id=?");
    if (since != null) sql.append(" AND created_at>=?");
    sql.append(" ORDER BY created_at ASC");
    if (limit > 0) sql.append(" LIMIT ").append(limit);

    Connection rabbit = null;
    Channel channel = null;
    if (!dryRun) {
      ConnectionFactory factory = new ConnectionFactory();
      factory.setHost(host);
      factory.setPort(port);
      factory.setUsername(username);
      factory.setPassword(rabbitPassword);
      rabbit = factory.newConnection("behavior-replay");
      channel = rabbit.createChannel();
    }

    int published = 0;
    long startedAt = System.currentTimeMillis();
    try (java.sql.Connection db = DriverManager.getConnection(jdbcUrl, user, password);
        PreparedStatement statement = db.prepareStatement(sql.toString())) {
      int index = 1;
      if (owner != null) statement.setString(index++, owner);
      if (since != null) statement.setTimestamp(index, since);
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          String payload = rows.getString(1);
          if (payload == null || payload.isBlank()) continue;
          if (channel != null) {
            channel.basicPublish(exchange, routingKey,
                new AMQP.BasicProperties.Builder()
                    .contentType("application/json")
                    .deliveryMode(2)
                    .build(),
                payload.getBytes(StandardCharsets.UTF_8));
          }
          published++;
          if (published % 1000 == 0)
            System.out.printf("已回灌 %d 条，用时 %d 秒%n", published,
                (System.currentTimeMillis() - startedAt) / 1000);
          throttle(published, startedAt, rate);
        }
      }
    } finally {
      if (channel != null) channel.close();
      if (rabbit != null) rabbit.close();
    }
    System.out.printf("回灌完成：%d 条（%s）%n", published, dryRun ? "dry-run，未发布" : "已发布");
  }

  /** 按目标速率节流，避免瞬间把队列和 Flink 打满。 */
  private static void throttle(int published, long startedAt, int rate) throws InterruptedException {
    long expectedMs = published * 1000L / rate;
    long elapsedMs = System.currentTimeMillis() - startedAt;
    if (expectedMs > elapsedMs) Thread.sleep(expectedMs - elapsedMs);
  }

  private static Instant parseInstant(String text) {
    try {
      return Instant.parse(text);
    } catch (Exception ignored) {
      return LocalDate.parse(text).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
    }
  }

  /** 解析 --key=value 形式的参数，无值参数视为开关。 */
  private static Map<String, String> parse(String[] args) {
    Map<String, String> options = new HashMap<>();
    for (String arg : args) {
      if (!arg.startsWith("--")) continue;
      String body = arg.substring(2);
      int split = body.indexOf('=');
      if (split < 0) options.put(body, "true");
      else options.put(body.substring(0, split), body.substring(split + 1));
    }
    return options;
  }

  private static String env(String key, String fallback) {
    String value = System.getenv(key);
    return value == null || value.isBlank() ? fallback : value;
  }
}
