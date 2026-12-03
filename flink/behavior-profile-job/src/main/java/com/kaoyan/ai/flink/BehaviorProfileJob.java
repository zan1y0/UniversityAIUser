package com.kaoyan.ai.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
        .addSource(new RabbitSource(host, port, rabbitUser, rabbitPassword, vhost, queue),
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
    private final String host;
    private final int port;
    private final String user;
    private final String password;
    private final String vhost;
    private final String queue;

    private transient Connection connection;
    private transient Channel channel;
    private transient BlockingQueue<String> buffer;
    private volatile boolean running = true;

    public RabbitSource(String host, int port, String user, String password, String vhost,
        String queue) {
      this.host = host;
      this.port = port;
      this.user = user;
      this.password = password;
      this.vhost = vhost;
      this.queue = queue;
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
      channel.basicQos(200);
      channel.basicConsume(queue, true, (tag, delivery) -> {
        String body = new String(delivery.getBody(), StandardCharsets.UTF_8);
        if (!buffer.offer(body))
          System.err.println("[behavior-profile] 缓冲已满，丢弃一条事件：" + body);
      }, tag -> System.err.println("[behavior-profile] 消费被取消：" + tag));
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
    public long dwellMs;
    public boolean correct;
    public long elapsedMs;
    public boolean cancelled;
    public String phase;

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
        JsonNode props = node.path("props");
        BehaviorEvent event = new BehaviorEvent();
        event.userId = node.path("userId").asText(null);
        event.sessionId = node.path("sessionId").asText(null);
        event.name = node.path("name").asText("");
        event.occurredAt = Instant.parse(node.path("occurredAt").asText()).toEpochMilli();
        event.page = node.path("page").asText("");
        event.module = node.path("module").asText(null);
        event.dwellMs = props.path("dwellMs").asLong(0);
        event.correct = props.path("correct").asBoolean(false);
        event.elapsedMs = props.path("elapsedMs").asLong(0);
        event.cancelled = props.path("cancelled").asBoolean(false);
        event.phase = props.path("phase").asText("");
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

  public static class ProfileWindow
      extends ProcessWindowFunction<BehaviorEvent, FeatureRow, String, TimeWindow> {
    private static final Set<String> STUDY_PAGES = Set.of(
        "/public-courses", "/professional-courses", "/qa", "/practice", "/planning", "/exams",
        "/interview");

    @Override
    public void process(String userId, Context context, Iterable<BehaviorEvent> elements,
        Collector<FeatureRow> out) {
      long studyMs = 0;
      long studyTodayMs = 0;
      int answers = 0;
      int correct = 0;
      double answerSeconds = 0;
      int qa = 0;
      int qaCancelled = 0;
      int examStart = 0;
      int examLeave = 0;
      int apiErrors = 0;
      int pageViews = 0;
      int planTasks = 0;
      int planDone = 0;
      long lastEvent = 0;
      Set<LocalDate> activeDays = new HashSet<>();
      LocalDate today = LocalDate.now(ZONE);

      for (BehaviorEvent event : elements) {
        LocalDate day = Instant.ofEpochMilli(event.occurredAt).atZone(ZONE).toLocalDate();
        activeDays.add(day);
        if (event.occurredAt > lastEvent) lastEvent = event.occurredAt;
        switch (event.name) {
          case "page_leave" -> {
            if (STUDY_PAGES.contains(event.page)) {
              studyMs += Math.max(0, event.dwellMs);
              if (day.equals(today)) studyTodayMs += Math.max(0, event.dwellMs);
            }
          }
          case "page_view" -> pageViews++;
          case "answer_submit" -> {
            answers++;
            if (event.correct) correct++;
            answerSeconds += Math.max(0, event.elapsedMs) / 1000.0;
          }
          case "qa_ask" -> {
            qa++;
            if (event.cancelled) qaCancelled++;
          }
          case "exam_session" -> {
            if ("start".equals(event.phase)) examStart++;
            if ("leave".equals(event.phase)) examLeave++;
          }
          case "task_complete" -> planDone++;
          case "plan_confirm", "plan_generate" -> planTasks++;
          case "api_error" -> apiErrors++;
          default -> {
          }
        }
      }

      double accuracy = answers >= 10 ? correct / (double) answers : Double.NaN;
      double avgSeconds = answers > 0 ? answerSeconds / answers : Double.NaN;
      double studyHours = studyMs / 3600000.0;
      double qaPerHour = studyHours > 0 ? qa / studyHours : Double.NaN;
      double escapeRate = (examStart + examLeave) > 0 ? examLeave / (double) (examStart + examLeave)
          : Double.NaN;
      double friction = pageViews > 0 ? Math.min(1, apiErrors / (double) pageViews) : 0;
      double completion = planTasks > 0 ? Math.min(1, planDone / (double) planTasks) : Double.NaN;

      ObjectNode metrics = MAPPER.createObjectNode();
      metrics.put("studyMinutesToday", Math.round(studyTodayMs / 60000.0));
      metrics.put("studyMinutes7d", Math.round(studyMs / 60000.0));
      metrics.put("activeDays7d", activeDays.size());
      metrics.put("currentStreakDays", streak(activeDays, today));
      putNullable(metrics, "practiceAccuracy7d", accuracy);
      putNullable(metrics, "avgAnswerSeconds7d", avgSeconds);
      putNullable(metrics, "qaCallsPerStudyHour7d", qaPerHour);
      metrics.put("aiDependencyScore", round(Math.min(1, (qaPerHour > 0 ? qaPerHour / 3 : 0) * 0.7
          + (qa > 0 ? qaCancelled / (double) qa : 0) * 0.3)));
      putNullable(metrics, "planCompletionRate7d", completion);
      putNullable(metrics, "mockExamEscapeRate", escapeRate);
      metrics.put("frictionScore", round(friction));
      metrics.put("churnRisk", round(Math.min(1,
          0.6 * (1 - activeDays.size() / 7.0) + 0.4 * friction)));
      if (lastEvent == 0) metrics.putNull("lastEventAt");
      else metrics.put("lastEventAt", Instant.ofEpochMilli(lastEvent).toString());

      ObjectNode payload = MAPPER.createObjectNode();
      payload.put("userId", userId);
      payload.put("computedAt", Instant.now().toString());
      payload.put("window", "realtime");
      payload.put("dataSource", "USER_BEHAVIOR_TRACKING");
      payload.put("derivedFrom", "behavior_events");
      payload.set("metrics", metrics);
      payload.set("tags", MAPPER.createArrayNode());

      FeatureRow row = new FeatureRow();
      row.id = userId + ":realtime";
      row.ownerId = userId;
      try {
        row.payload = MAPPER.writeValueAsString(payload);
      } catch (Exception error) {
        return;
      }
      out.collect(row);
    }

    private static int streak(Set<LocalDate> days, LocalDate today) {
      int streak = 0;
      LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
      while (days.contains(cursor)) {
        streak++;
        cursor = cursor.minusDays(1);
      }
      return streak;
    }

    private static void putNullable(ObjectNode node, String field, double value) {
      if (Double.isNaN(value) || Double.isInfinite(value)) node.putNull(field);
      else node.put(field, round(value));
    }

    private static double round(double value) {
      return Math.round(value * 1000) / 1000.0;
    }
  }
}
