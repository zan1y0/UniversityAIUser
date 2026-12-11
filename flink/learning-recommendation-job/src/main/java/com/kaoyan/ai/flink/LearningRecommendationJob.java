/**
 * 文件说明：Flink 实时推荐作业。消费 learning-behavior 答题事件，按“学生 + 科目 + 叶子知识点 + 题型”
 * 维护确定性状态，输出 targetDifficulty、薄弱统计、升级/补练原因，供 Spring Boot 从真实题库选题。
 */
package com.kaoyan.ai.flink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.time.Instant;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.serialization.SimpleStringSchema;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.api.java.utils.ParameterTool;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.RestartStrategyOptions;
import org.apache.flink.connector.kafka.sink.KafkaRecordSerializationSchema;
import org.apache.flink.connector.kafka.sink.KafkaSink;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

public final class LearningRecommendationJob {
  private static final ObjectMapper MAPPER = RecommendationRules.MAPPER;

  private LearningRecommendationJob() {}

  public static void main(String[] args) throws Exception {
    ParameterTool params = ParameterTool.fromArgs(args);
    String bootstrap = params.get("bootstrap", "kafka:9092");
    String topic = params.get("topic", "learning-behavior");
    String stateTopic = params.get("state-topic", "learning-recommendation-state");
    String group = params.get("group", "kaoyan-learning-flink");
    String checkpoint = params.get("checkpoint", "file:///opt/flink/checkpoints");

    StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
    env.setParallelism(params.getInt("parallelism", 2));
    env.enableCheckpointing(30_000, CheckpointingMode.EXACTLY_ONCE);
    env.getCheckpointConfig().setCheckpointStorage(checkpoint);
    env.getCheckpointConfig().setMinPauseBetweenCheckpoints(5_000);
    env.getCheckpointConfig().setCheckpointTimeout(60_000);
    env.getCheckpointConfig().setMaxConcurrentCheckpoints(1);
    env.getCheckpointConfig()
        .setExternalizedCheckpointCleanup(CheckpointConfig.ExternalizedCheckpointCleanup.RETAIN_ON_CANCELLATION);
    Configuration conf = new Configuration();
    conf.set(RestartStrategyOptions.RESTART_STRATEGY, "fixed-delay");
    conf.set(RestartStrategyOptions.RESTART_STRATEGY_FIXED_DELAY_ATTEMPTS, 3);
    conf.set(RestartStrategyOptions.RESTART_STRATEGY_FIXED_DELAY_DELAY, Duration.ofSeconds(5));
    conf.set(CheckpointingOptions.LOCAL_RECOVERY, true);
    env.configure(conf);

    KafkaSource<String> source =
        KafkaSource.<String>builder()
            .setBootstrapServers(bootstrap)
            .setTopics(topic)
            .setGroupId(group)
            .setStartingOffsets(OffsetsInitializer.earliest())
            .setValueOnlyDeserializer(new SimpleStringSchema())
            .build();

    WatermarkStrategy<String> watermarks =
        WatermarkStrategy.<String>forBoundedOutOfOrderness(Duration.ofSeconds(30))
            .withTimestampAssigner((event, previous) -> timestampOf(event))
            .withIdleness(Duration.ofMinutes(1));

    DataStream<String> state =
        env.fromSource(source, watermarks, "learning-behavior")
            .filter(LearningRecommendationJob::isAnswerEvent)
            .keyBy(LearningRecommendationJob::learningKey)
            .process(new RecommendationProcessFunction(new RecommendationRules.Settings(
                params.getInt("recent-count", 5), params.getInt("upgrade-count", 3),
                params.getInt("minimum-samples", 3), params.getDouble("weak-rate", 0.6)))).uid("leaf-recommendation-v2")
            .name("learning-recommendation-state");

    KafkaSink<String> sink =
        KafkaSink.<String>builder()
            .setBootstrapServers(bootstrap)
            .setDeliveryGuarantee(org.apache.flink.connector.base.DeliveryGuarantee.AT_LEAST_ONCE)
            .setRecordSerializer(
                KafkaRecordSerializationSchema.builder()
                    .setTopic(stateTopic)
                    .setKeySerializationSchema(
                        (String value) -> userId(value).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .setValueSerializationSchema(new SimpleStringSchema())
                    .build())
            .build();
    state.sinkTo(sink).name("learning-recommendation-state-kafka");
    state.print("recommendation-state");

    env.execute("learning-recommendation-job");
  }

  static boolean isAnswerEvent(String raw) {
    try {
      JsonNode n = MAPPER.readTree(raw);
      return "answer_submit".equals(n.path("eventType").asText())
          && !n.path("userId").asText("").isBlank()
          && !n.path("attemptId").asText("").isBlank()
          && n.path("correct").isBoolean()
          && !n.path("knowledgeId").asText("").isBlank()
          && !n.path("subjectId").asText("").isBlank()
          && !n.path("kind").asText("").isBlank();
    } catch (Exception e) {
      return false;
    }
  }

  static String learningKey(String raw) {
    try {
      JsonNode n = MAPPER.readTree(raw);
      return n.path("userId").asText() + "|" + n.path("subjectId").asText()
          + "|" + n.path("knowledgeId").asText();
    } catch (Exception e) {
      throw new IllegalArgumentException("无效学习事件", e);
    }
  }

  static String userId(String raw) {
    try {
      return MAPPER.readTree(raw).path("userId").asText("");
    } catch (Exception e) {
      return "";
    }
  }

  static long timestampOf(String raw) {
    try {
      String text = MAPPER.readTree(raw).path("timestamp").asText("");
      return text.isBlank() ? System.currentTimeMillis() : Instant.parse(text).toEpochMilli();
    } catch (Exception e) {
      return System.currentTimeMillis();
    }
  }

  /** 每个学生一个 KeyedState；规则细节集中在 RecommendationRules，便于单测。 */
  public static class RecommendationProcessFunction extends KeyedProcessFunction<String, String, String> {
    private transient ValueState<String> historyState;
    private final RecommendationRules.Settings settings;

    public RecommendationProcessFunction(RecommendationRules.Settings settings) { this.settings = settings; }

    @Override
    public void open(Configuration parameters) {
      historyState = getRuntimeContext().getState(new ValueStateDescriptor<>("learning-history", String.class));
    }

    @Override
    public void processElement(String raw, Context ctx, Collector<String> out) throws Exception {
      ObjectNode history =
          historyState.value() == null
              ? MAPPER.createObjectNode()
              : (ObjectNode) MAPPER.readTree(historyState.value());
      ObjectNode result = RecommendationRules.apply(history, MAPPER.readTree(raw), settings);
      if (result == null) return;
      historyState.update(result.toString());
      out.collect(result.toString());
    }
  }
}
