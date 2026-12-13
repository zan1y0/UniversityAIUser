/**
 * 文件说明：学习行为 Kafka 配置，声明 Topic、生产者、消费者与保留策略。
 */
package com.kaoyan.ai.infrastructure.learning;

import java.util.*;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.*;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.stereotype.Component;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * Kafka 开发环境配置。Topic 以 userId 为消息键，日志保留 3 天；业务历史仍保存在关系库。
 */
@Configuration
public class LearningKafkaConfig {
  public static final String DEFAULT_BOOTSTRAP = "127.0.0.1:9092";
  public static final String DEFAULT_TOPIC = "learning-behavior";
  public static final String DEFAULT_STATE_TOPIC = "learning-recommendation-state";

  @Value("${app.learning.kafka.bootstrap-servers:" + DEFAULT_BOOTSTRAP + "}")
  private String bootstrap;

  @Value("${app.learning.kafka.topic:" + DEFAULT_TOPIC + "}")
  private String topic;

  @Value("${app.learning.kafka.state-topic:" + DEFAULT_STATE_TOPIC + "}")
  private String stateTopic;

  @Value("${app.learning.kafka.retention-ms:259200000}")
  private long retentionMs;

  /** 学习行为 Topic：显式 delete + 3 天保留。 */
  @Bean
  @ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
  public NewTopic learningBehaviorTopic() { // 学习行为 Topic：显式 delete + 3 天保留。
    Map<String, String> configs = new HashMap<>();
    configs.put("cleanup.policy", "delete");
    configs.put("retention.ms", Long.toString(retentionMs));
    return TopicBuilder.name(topic).partitions(3).replicas(1).configs(configs).build();
  }

  /** Flink 推荐依据 Topic：只保存可重放的状态快照，同样 3 天保留。 */
  @Bean
  @ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
  public NewTopic recommendationStateTopic() { // Flink 推荐依据 Topic：只保存可重放的状态快照，同样 3 天保留。
    Map<String, String> configs = new HashMap<>();
    configs.put("cleanup.policy", "delete");
    configs.put("retention.ms", Long.toString(retentionMs));
    return TopicBuilder.name(stateTopic).partitions(3).replicas(1).configs(configs).build();
  }

  @Bean
  public KafkaAdmin kafkaAdmin() { // 创建用于管理学习事件主题的 Kafka 管理组件。
    Map<String, Object> configs = new HashMap<>();
    configs.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
    configs.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
    configs.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5000);
    KafkaAdmin admin = new KafkaAdmin(configs);
    admin.setFatalIfBrokerNotAvailable(false);
    return admin;
  }

  @Bean
  @ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
  public ProducerFactory<String, String> learningProducerFactory() { // 创建学习事件的 Kafka 生产者工厂。
    Map<String, Object> configs = new HashMap<>();
    configs.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
    configs.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    configs.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    configs.put(ProducerConfig.ACKS_CONFIG, "all");
    configs.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
    configs.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 5000);
    configs.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10000);
    configs.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
    return new DefaultKafkaProducerFactory<>(configs);
  }

  @Bean
  @ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
  public KafkaTemplate<String, String> learningKafkaTemplate(
      ProducerFactory<String, String> learningProducerFactory) { // 创建用于发送学习事件的 Kafka 模板。
    return new KafkaTemplate<>(learningProducerFactory);
  }

  @Bean
  public ConsumerFactory<String, String> learningConsumerFactory(
      @Value("${app.learning.kafka.group-id:kaoyan-learning-api}") String groupId) { // 创建学习推荐状态的 Kafka 消费者工厂。
    Map<String, Object> configs = new HashMap<>();
    configs.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
    configs.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
    configs.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
    configs.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
    configs.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    configs.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
    return new DefaultKafkaConsumerFactory<>(configs);
  }

  @Bean
  public ConcurrentKafkaListenerContainerFactory<String, String> learningKafkaListenerContainerFactory(
      ConsumerFactory<String, String> learningConsumerFactory) { // 创建学习推荐状态监听容器工厂。
    ConcurrentKafkaListenerContainerFactory<String, String> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    factory.setConsumerFactory(learningConsumerFactory);
    factory.getContainerProperties().setAckMode(
        org.springframework.kafka.listener.ContainerProperties.AckMode.RECORD);
    return factory;
  }

  /**
   * 已存在的 Topic 不会被 KafkaAdmin 自动改配置，这里显式 alter，保证 3 天保留在重复启动后仍成立。
   */
  @Component
  @ConditionalOnProperty(name = "app.learning.kafka.enabled", havingValue = "true")
  public static class TopicRetentionEnforcer implements ApplicationRunner {
    private final KafkaAdmin admin;
    private final String topic;
    private final String stateTopic;
    private final String retentionMs;

    public TopicRetentionEnforcer(
        KafkaAdmin admin,
        @Value("${app.learning.kafka.topic:" + DEFAULT_TOPIC + "}") String topic,
        @Value("${app.learning.kafka.state-topic:" + DEFAULT_STATE_TOPIC + "}") String stateTopic,
        @Value("${app.learning.kafka.retention-ms:259200000}") String retentionMs) { // 初始化TopicRetentionEnforcer，保存依赖或初始数据。
      this.admin = admin;
      this.topic = topic;
      this.stateTopic = stateTopic;
      this.retentionMs = retentionMs;
    }

    @Override
    public void run(ApplicationArguments args) { // 在启动时应用 Kafka 主题保留策略。
      try (AdminClient client = AdminClient.create(admin.getConfigurationProperties())) {
        for (String name : List.of(topic, stateTopic)) {
          Config config =
              new Config(
                  List.of(
                      new ConfigEntry("cleanup.policy", "delete"),
                      new ConfigEntry("retention.ms", retentionMs)));
          ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, name);
          client.alterConfigs(Map.of(resource, config)).all().get();
        }
      } catch (Exception ignored) {
        // Kafka 未启动时不影响答题主流程，待 Kafka 恢复后由后台投递任务继续。
      }
    }
  }
}
