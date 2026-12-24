/**
 * 文件说明：STOMP 消息入口。
 */
package com.kaoyan.ai.controller.messaging;

import com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway;

import static com.kaoyan.ai.common.util.Jsons.parse;
import static com.kaoyan.ai.common.util.Jsons.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.messaging.MessagingService;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

/**
 * STOMP 消息入口。
 * <p>只负责协议校验与结果回报，好友关系、幂等、行锁、持久化全部复用 {@link MessagingService}，
 * 因此 REST 发送与 WebSocket 发送共用同一条业务链路和同一套提交后事件。</p>
 * <p>发送者只能来自 CONNECT 建立的 Principal；载荷里出现 senderId 会被直接拒绝，
 * 不会出现“客户端冒充他人发送”。</p>
 */
@Controller
public class ChatMessagingController {
  private static final Logger log = LoggerFactory.getLogger(ChatMessagingController.class);
  private static final Pattern UUID =
      Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  private static final List<String> FIELDS = List.of("peerId", "groupId", "clientId", "content");

  private final MessagingService messages;
  private final ChatRealtimeGateway gateway;

  /**
   * @param messages 站内消息业务服务
   * @param gateway 实时推送网关
   */
  public ChatMessagingController(MessagingService messages, ChatRealtimeGateway gateway) { // 初始化ChatMessagingController，保存依赖或初始数据。
    this.messages = messages;
    this.gateway = gateway;
  }

  /**
   * 发送一条聊天消息；成功与失败都以业务 ACK 回到发送者。
   * <p>ACK 表示“服务端已提交数据库”，不代表接收方已收到；接收方是否收到要由客户端回执另行表达。</p>
   *
   * @param principal 连接身份，发送者只能是这里的用户
   * @param message 原始 STOMP 消息，正文按 JSON 解析
   */
  /*
  * - 检查是否存在登录身份。
- 将消息载荷解析为 JSON。
- 检查字段是否在允许范围内。
- 检查接收者 ID 是否为 UUID。
- 将数据交给业务服务
  * */

  // 【答辩】STOMP 发消息入口：发送者只能来自 Principal；业务层写库成功后 ack，失败 nak。
  @MessageMapping("/chat.send")
  public void send(Principal principal, Message<?> message) { // 发送一条聊天消息。
    String user = principal == null ? null : principal.getName();
    String clientId = "";
    try {
      if (user == null) throw new ApiException(401, "UNAUTHENTICATED", "请先登录");
      var body = body(message.getPayload());
      clientId = text(body, "clientId");
      rejectUnknown(body);
      boolean direct = body.hasNonNull("peerId");
      boolean grouped = body.hasNonNull("groupId");
      if (direct == grouped) throw new ApiException(422, "VALIDATION_FAILED", "必须且只能提供 peerId 或 groupId");
      if (direct) {
        String peer = text(body, "peerId");
        if (!UUID.matcher(peer).matches()) throw new ApiException(422, "VALIDATION_FAILED", "peerId 必须为 UUID");
        var outcome = messages.sendOutcome(user, peer, body);
        gateway.ack(user, text(outcome.message(), "clientId"), outcome.message());
      } else {
        String group = text(body, "groupId");
        if (!UUID.matcher(group).matches()) throw new ApiException(422, "VALIDATION_FAILED", "groupId 必须为 UUID");
        var outcome = messages.sendGroupOutcome(user, group, body);
        gateway.ack(user, text(outcome.message(), "clientId"), outcome.message());
      }
    } catch (ApiException error) {
      gateway.nak(user, clientId, error.code(), error.getMessage());
    } catch (RuntimeException error) {
      log.warn("WebSocket 发送失败：{}", error.getMessage());
      gateway.nak(user, clientId, "INTERNAL_ERROR", "消息发送失败，请重试");
    }
  }

  /**
   * 客户端完成订阅后调用：服务端下发好友在线快照与同步信号，用于重连补拉。
   *
   * @param principal 连接身份
   */
  @MessageMapping("/chat.ready")
  public void ready(Principal principal) { // 客户端完成订阅后调用：服务端下发好友在线快照与同步信号，用于重连补拉。
    if (principal == null) return;
    gateway.snapshot(principal.getName());
  }

  /**
   * 只接受 peerId、groupId、clientId、content 四个字段，其中 peerId 与 groupId 必须二选一；
   * 出现 senderId 等字段说明客户端试图越权。
   *
   * @param body 客户端载荷
   */
  private void rejectUnknown(JsonNode body) { // 只接受 peerId、groupId、clientId、content 四个字段。
    var names = body.fieldNames();
    while (names.hasNext()) {
      String name = names.next();
      if (!FIELDS.contains(name)) throw new ApiException(422, "VALIDATION_FAILED", "不支持的字段：" + name);
    }
  }

  /**
   * 把 STOMP 正文解析为 JSON；文本、字节与已解析的节点都接受。
   *
   * @param payload STOMP 帧正文
   * @return JSON 对象
   */
  private JsonNode body(Object payload) { // 把 STOMP 正文解析为 JSON。
    try {
      if (payload instanceof JsonNode node) {
        if (!node.isObject()) throw new ApiException(422, "VALIDATION_FAILED", "消息载荷必须是 JSON 对象");
        return node;
      }
      String text = payload instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(payload);
      var node = parse(text);
      if (node == null || !node.isObject()) throw new ApiException(422, "VALIDATION_FAILED", "消息载荷必须是 JSON 对象");
      return node;
    } catch (ApiException error) {
      throw error;
    } catch (RuntimeException error) {
      throw new ApiException(422, "VALIDATION_FAILED", "消息载荷不是合法 JSON");
    }
  }
}
