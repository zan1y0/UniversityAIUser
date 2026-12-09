package com.kaoyan.ai.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.behavior.BehaviorMetrics;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.MapFunction;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.connector.jdbc.JdbcConnectionOptions;
import org.apache.flink.connector.jdbc.JdbcExecutionOptions;
import org.apache.flink.connector.jdbc.JdbcSink;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.source.RichSourceFunction;
import org.apache.flink.streaming.api.functions.source.SourceFunction.SourceContext;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.SlidingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BehaviorProfileJob {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  public static void main(String[] args) throws Exception {
    String host = env("RABBITMQ_HOST", "127.0.0.1");
    int port = Integer.parseInt(env("RABBITMQ_PORT", "5672"));
    String rabbitUser = env("RABBITMQ_USERNAME", "guest");
    String rabbitPassword = env("RABBITMQ_PASSWORD", "guest");
    String vhost = env("RABBITMQ_VHOST", "/");
    String queue = env("RABBITMQ_QUEUE", "kaoyan.behavior.flink");
    String jdbcUrl = env("MYSQL_URL",
        "jdbc:mysql://127.0.0.1:3306/kaoyan_ai?useSSL=false&serverTimezone=Asia/Shanghai");
    String user = env("MYSQL_USER", "dev01");
    String password = env("MYSQL_PASSWORD", "123456");

    StreamExecutionEnvironment environment = StreamExecutionEnvironment.getExecutionEnvironment();
    environment.enableCheckpointing(60000, CheckpointingMode.EXACTLY_ONCE);
    environment.getCheckpointConfig().setMinPauseBetweenCheckpoints(30000);
    environment.getCheckpointConfig().setCheckpointTimeout(600000);

    DataStream<BehaviorEvent> events = environment
        .addSource(new RabbitSource(host, port, rabbitUser, rabbitPassword, vhost, queue,
            env("RABBITMQ_EXCHANGE", "kaoyan.behavior.exchange"),
            env("RABBITMQ_ROUTING_KEY", "behavior.event"),
            env("RABBITMQ_EVENT_QUEUE", "kaoyan.behavior.events"),
            env("RABBITMQ_DLX", "kaoyan.behavior.dlx"),
            env("RABBITMQ_DLQ", "kaoyan.behavior.dlq"),
            env("RABBITMQ_DLQ_KEY", "behavior.dead")),
            "behavior-events")
        .assignTimestampsAndWatermarks(WatermarkStrategy.<String>forBoundedOutOfOrderness(
                java.time.Duration.ofSeconds(5))
            .withTimestampAssigner((json, timestamp) -> BehaviorEvent.occurredAt(json)))
        .map(new Parser())
        .filter(event -> event != null && event.userId != null && !event.userId.isBlank())
        .name("parse");

    events.keyBy(event -> event.userId)
        .window(SlidingEventTimeWindows.of(
            java.time.Duration.ofMinutes(Long.parseLong(env("WINDOW_MINUTES", "10080"))),
            java.time.Duration.ofMinutes(Long.parseLong(env("SLIDE_MINUTES", "60")))))
        .process(new ProfileWindow())
        .name("profile-window")
        .addSink(JdbcSink.sink(
            "INSERT INTO behavior_features (id, owner_id, version, payload, created_at, updated_at) "
                + "VALUES (?,?,1,?,NOW(3),NOW(3)) ON DUPLICATE KEY UPDATE payload=VALUES(payload), "
                + "version=version+1, updated_at=NOW(3)",
            (statement, row) -> {
              statement.setString(1, row.id);
              statement.setString(2, row.ownerId);
              statement.setString(3, row.payload);
            },
            JdbcExecutionOptions.builder().withBatchSize(50).withBatchIntervalMs(2000)
                .withMaxRetries(3).build(),
            new JdbcConnectionOptions.JdbcConnectionOptionsBuilder()
                .withUrl(jdbcUrl).withUsername(user).withPassword(password).build()))
        .name("mysql-feature-sink");

    environment.execute("behavior-profile-job");
  }

  private static String env(String key, String fallback) {
    String value = System.getenv(key);
    return value == null || value.isBlank() ? fallback : value;
  }

  /**
   * RabbitMQ 数据源。
   *
   * <p>open 阶段建立连接并注册投递回调，回调把消息放进本地缓冲队列，run 阶段逐条发出。
   * 这里用 autoAck，语义是至多一次：作业崩溃时在途消息可能丢失，但特征按窗口重算，
   * 丢单条只会影响该窗口精度，不会写出错误状态。要求严格不丢时应改为手动确认，
   * 并在 checkpoint 完成后 ack。</p>
   */
  public static class RabbitSource extends RichSourceFunction<String> {
    private static final Logger LOG = LoggerFactory.getLogger(RabbitSource.class);
    private final String host;
    private final int port;
    private final String user;
    private final String password;
    private final String vhost;
    private final String queue;
    private final String exchange;
    private final String routingKey;
    private final String eventQueue;
    private final String deadLetterExchange;
    private final String deadLetterQueue;
    private final String deadLetterRoutingKey;

    private transient Connection connection;
    private transient Channel channel;
    private transient BlockingQueue<String> buffer;
    private volatile boolean running = true;

    public RabbitSource(String host, int port, String user, String password, String vhost,
        String queue, String exchange, String routingKey, String eventQueue,
        String deadLetterExchange, String deadLetterQueue, String deadLetterRoutingKey) {
      this.host = host;
      this.port = port;
      this.user = user;
      this.password = password;
      this.vhost = vhost;
      this.queue = queue;
      this.exchange = exchange;
      this.routingKey = routingKey;
      this.eventQueue = eventQueue;
      this.deadLetterExchange = deadLetterExchange;
      this.deadLetterQueue = deadLetterQueue;
      this.deadLetterRoutingKey = deadLetterRoutingKey;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
      buffer = new LinkedBlockingQueue<>(5000);
      ConnectionFactory factory = new ConnectionFactory();
      factory.setHost(host);
      factory.setPort(port);
      factory.setUsername(user);
      factory.setPassword(password);
      factory.setVirtualHost(vhost);
      factory.setAutomaticRecoveryEnabled(true);
      factory.setNetworkRecoveryInterval(5000);
      connection = factory.newConnection("flink-behavior-profile");
      channel = connection.createChannel();
      declareTopology(channel);
      channel.basicQos(200);
      LOG.info("行为事件源已连接：{}:{} 队列={}", host, port, queue);
      channel.basicConsume(queue, true, (tag, delivery) -> {
        String body = new String(delivery.getBody(), StandardCharsets.UTF_8);
        if (!buffer.offer(body))
          System.err.println("[behavior-profile] 缓冲已满，丢弃一条事件：" + body);
      }, tag -> System.err.println("[behavior-profile] 消费被取消：" + tag));
    }

    /**
     * 幂等声明交换机、队列、绑定与死信拓扑。
     *
     * <p>参数与后端 Spring 声明保持一致（durable + x-dead-letter-*），
     * 这样作业可以独立启动，不必等后端先把队列建出来。</p>
     */
    private void declareTopology(Channel ch) throws java.io.IOException {
      ch.exchangeDeclare(exchange, "topic", true);
      ch.exchangeDeclare(deadLetterExchange, "direct", true);
      Map<String, Object> args = new HashMap<>();
      args.put("x-dead-letter-exchange", deadLetterExchange);
      args.put("x-dead-letter-routing-key", deadLetterRoutingKey);
      ch.queueDeclare(eventQueue, true, false, false, args);
      ch.queueDeclare(queue, true, false, false, args);
      ch.queueDeclare(deadLetterQueue, true, false, false, null);
      ch.queueBind(eventQueue, exchange, routingKey);
      ch.queueBind(queue, exchange, routingKey);
      ch.queueBind(deadLetterQueue, deadLetterExchange, deadLetterRoutingKey);
    }

    @Override
    public void run(SourceContext<String> ctx) throws Exception {
      while (running) {
        String message = buffer.poll(500, TimeUnit.MILLISECONDS);
        if (message != null) ctx.collect(message);
      }
    }

    @Override
    public void cancel() {
      running = false;
    }

    @Override
    public void close() throws Exception {
      running = false;
      try {
        if (channel != null && channel.isOpen()) channel.close();
      } catch (Exception ignored) {
      }
      try {
        if (connection != null && connection.isOpen()) connection.close();
      } catch (Exception ignored) {
      }
    }
  }

  public static class BehaviorEvent implements java.io.Serializable {
    public String userId;
    public String sessionId;
    public String name;
    public long occurredAt;
    public String page;
    public String module;
    /** 原始事件 JSON，窗口内直接复用后端 BehaviorMetrics 计算，避免字段级口径漂移。 */
    public String raw;

    public static long occurredAt(String json) {
      try {
        return Instant.parse(MAPPER.readTree(json).path("occurredAt").asText()).toEpochMilli();
      } catch (Exception error) {
        return 0L;
      }
    }
  }

  public static class Parser implements MapFunction<String, BehaviorEvent> {
    @Override
    public BehaviorEvent map(String json) {
      try {
        JsonNode node = MAPPER.readTree(json);
        BehaviorEvent event = new BehaviorEvent();
        event.userId = node.path("userId").asText(null);
        event.sessionId = node.path("sessionId").asText(null);
        event.name = node.path("name").asText("");
        event.occurredAt = Instant.parse(node.path("occurredAt").asText()).toEpochMilli();
        event.page = node.path("page").asText("");
        event.module = node.path("module").asText(null);
        event.raw = json;
        return event;
      } catch (Exception error) {
        return null;
      }
    }
  }

  public static class FeatureRow {
    public String id;
    public String ownerId;
    public String payload;
  }

  /**
   * 窗口聚合：复用后端 {@link BehaviorMetrics}，一次窗口算出两份快照。
   *
   * <p>同一个窗口既写 {@code {userId}:realtime} 也写 {@code {userId}:7d}，
   * 指标与标签都由同一份共享算法产出，避免 Flink 与 Spring 兜底两条路径口径漂移，
   * 也让切换到 Flink 后 7 天特征与画像标签不再缺失。</p>
   */
  public static class ProfileWindow
      extends ProcessWindowFunction<BehaviorEvent, FeatureRow, String, TimeWindow> {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileWindow.class);

    @Override
    public void process(String userId, Context context, Iterable<BehaviorEvent> elements,
        Collector<FeatureRow> out) {
      List<ObjectNode> events = new ArrayList<>();
      long count = 0;
      for (BehaviorEvent event : elements) {
        count++;
        if (event.raw == null) continue;
        try {
          events.add((ObjectNode) MAPPER.readTree(event.raw));
        } catch (Exception error) {
          // 单条解析失败只影响该条事件，不阻断整个窗口。
        }
      }
      LOG.debug("窗口结算 userId={} 事件数={} 窗口={}-{}", userId, count,
          Instant.ofEpochMilli(context.window().getStart()),
          Instant.ofEpochMilli(context.window().getEnd()));
      emit(userId, events, "realtime", out);
      emit(userId, events, "7d", out);
    }

    private static void emit(String userId, List<ObjectNode> events, String window,
        Collector<FeatureRow> out) {
      ObjectNode payload = BehaviorMetrics.snapshot(events, userId, window);
      FeatureRow row = new FeatureRow();
      row.id = userId + ":" + window;
      row.ownerId = userId;
      try {
        row.payload = MAPPER.writeValueAsString(payload);
      } catch (Exception error) {
        return;
      }
      out.collect(row);
    }
  }
}
