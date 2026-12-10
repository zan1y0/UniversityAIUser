/**
 * 文件说明：行为事件消费者确认语义测试，验证落库成功才 ack、失败转死信而不是静默丢弃。
 */
package com.kaoyan.ai.service.behavior;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.infrastructure.mq.BehaviorEventConsumer;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 消费端语义：成功 ack、重复 ack、失败 nack 且不重回队列。 */
class BehaviorEventConsumerTest {

  @Test
  void acksAfterSuccessfulInsert() throws IOException {
    RecordRepository db = mock(RecordRepository.class);
    Channel channel = mock(Channel.class);
    new BehaviorEventConsumer(db).onMessage(message(), channel, 7L);
    verify(db).create(eq("behavior_events"), anyString(), anyString(), any(ObjectNode.class));
    verify(channel).basicAck(7L, false);
    verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
  }

  @Test
  void duplicateDeliveryIsAcknowledged() throws IOException {
    RecordRepository db = mock(RecordRepository.class);
    doThrow(new IllegalStateException("Duplicate entry for key 'PRIMARY'"))
        .when(db)
        .create(eq("behavior_events"), anyString(), anyString(), any(ObjectNode.class));
    Channel channel = mock(Channel.class);
    new BehaviorEventConsumer(db).onMessage(message(), channel, 8L);
    verify(channel).basicAck(8L, false);
    verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
  }

  @Test
  void databaseFailureGoesToDeadLetterWithoutRequeue() throws IOException {
    RecordRepository db = mock(RecordRepository.class);
    doThrow(new IllegalStateException("数据库连接中断"))
        .when(db)
        .create(eq("behavior_events"), anyString(), anyString(), any(ObjectNode.class));
    Channel channel = mock(Channel.class);
    new BehaviorEventConsumer(db).onMessage(message(), channel, 9L);
    verify(channel).basicNack(9L, false, false);
    verify(channel, never()).basicAck(anyLong(), anyBoolean());
  }

  private static String message() {
    ObjectNode event = com.kaoyan.ai.common.Jsons.obj();
    event.put("eventId", UUID.randomUUID().toString());
    event.put("userId", "11111111-1111-4111-8111-111111111111");
    event.put("name", "page_view");
    event.put("page", "/qa");
    event.put("occurredAt", Instant.now().toString());
    event.putObject("props").put("entry", "route");
    return event.toString();
  }
}
