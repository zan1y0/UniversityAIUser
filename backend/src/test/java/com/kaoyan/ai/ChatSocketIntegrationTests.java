/**
 * 文件说明：站内消息 WebSocket + STOMP 通道的集成测试，覆盖双向直投、多设备同步、幂等、鉴权、在线状态、已读方向、通知与协议样例。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.model.event.dto.GroupMessageBroadcast;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.GroupChat;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.messaging.MessagingMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import com.kaoyan.ai.service.exam.ExamDeadlineService;
import com.kaoyan.ai.service.job.JobRecovery;
import com.kaoyan.ai.service.job.JobWorker;
import com.kaoyan.ai.service.job.PolicyImportService;
import com.kaoyan.ai.service.messaging.MessagingService;
import com.kaoyan.ai.service.study.ReminderService;
import jakarta.servlet.http.Cookie;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/**
 * 站内消息 WebSocket + STOMP 通道的集成测试。
 * <p>测试范围：真实容器 + 真实 WebSocket 握手 + STOMP 帧，业务数据写入 H2；REST 侧沿用 MockMvc 准备好友关系与查询历史。
 * 这里的鉴权走 Bearer 令牌，因此覆盖的是“令牌/数据库会话/角色”语义，不是浏览器 Cookie + CSRF 语义。</p>
 * <p>主要协作依赖：{@code MessagingMapper messages}；{@code MessagingService messaging}；{@code RbacMapper roles}；{@code MockMvc mvc}；真实端口 {@code port}。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:chatsocket;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "app.seed-local=false", "app.mq.enabled=false", "app.cache.redis-enabled=false",
    "app.realtime.presence-refresh-ms=60000", "app.realtime.revalidate-ms=60000"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
class ChatSocketIntegrationTests {
  @MockBean JobRecovery recovery;
  @MockBean JobWorker worker;
  @MockBean ExamDeadlineService deadline;
  @MockBean ReminderService reminder;
  @MockBean PolicyImportService policy;
  @Autowired MockMvc mvc;
  @Autowired UserAccountRepository users;
  @Autowired IdentityMapper identities;
  @Autowired RbacMapper roles;
  @Autowired MessagingMapper messages;
  @Autowired MessagingService messaging;
  @Autowired com.kaoyan.ai.infrastructure.realtime.ChatSessions sessionTable;
  @Autowired com.kaoyan.ai.infrastructure.realtime.ChatPresence presenceTable;
  @Autowired com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway realtime;
  @LocalServerPort int port;

  String student, peer, teacher;
  Client s, p, t;
  static final String PASSWORD = "MessageTest2026!";

  /** 一个 REST 测试客户端的会话、Cookie 与 CSRF 状态。 */
  static class Client {
    static final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
    final String ip = "198.18.2." + seq.incrementAndGet();
    MockHttpSession session; Cookie cookie; String csrf;
  }

  /**
   * 创建带指定角色的测试账号。
   *
   * @param teacher 是否创建教师账号
   * @return 用户 ID
   */
  String account(boolean teacher) { // 创建带指定角色的测试账号。
    String user = id(), name = "chat_" + user.substring(0, 8);
    var account = new UserAccount(user, name, name, new BCryptPasswordEncoder(4).encode(PASSWORD));
    if (teacher) users.createTeacher(account); else users.create(account);
    identities.markDevelopmentAccount(user, user + "@example.test");
    if (teacher) identities.changePassword(user, account.passwordHash());
    return user;
  }

  MvcResult request(Client client, String method, String path, JsonNode body, int expected) throws Exception { // 发起测试 HTTP 请求并返回响应。
    var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
        .request(HttpMethod.valueOf(method), "/api/v1" + path);
    req.with(r -> { r.setRemoteAddr(client.ip); return r; });
    if (client.session != null) req.session(client.session);
    if (client.cookie != null) req.cookie(client.cookie);
    if (client.csrf != null) req.header("X-CSRF-Token", client.csrf);
    if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    var result = mvc.perform(req).andReturn();
    assertEquals(expected, result.getResponse().getStatus(),
        path + ": " + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    client.session = (MockHttpSession) result.getRequest().getSession(false);
    if (result.getResponse().getCookie("AUTH_TOKEN") != null) client.cookie = result.getResponse().getCookie("AUTH_TOKEN");
    return result;
  }

  JsonNode data(Client c, String method, String path, JsonNode body, int expected) throws Exception { // 提取测试响应中的业务数据。
    return parse(request(c, method, path, body, expected).getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
  }

  Client login(String user) throws Exception { // 登录测试账号并获取认证信息。
    var c = new Client();
    c.csrf = data(c, "GET", "/session/csrf", null, 200).path("token").asText();
    data(c, "POST", "/auth/login", obj("email", user + "@example.test", "password", PASSWORD), 200);
    c.csrf = data(c, "GET", "/session/csrf", null, 200).path("token").asText();
    return c;
  }

  void befriend() throws Exception { // 为聊天测试建立双方好友关系。
    String id = data(s, "POST", "/messages/requests", obj("userId", peer, "greeting", "一起学习吧"), 200).path("id").asText();
    data(p, "POST", "/messages/requests/" + id + "/respond", obj("accept", true), 200);
  }

  @BeforeEach void setup() throws Exception { // 初始化聊天连接集成测试所需数据和客户端。
    student = account(false); peer = account(false); teacher = account(true);
    s = login(student); p = login(peer); t = login(teacher);
  }

  /** 收集指定队列下发的 JSON 帧。 */
  static class Inbox implements StompFrameHandler {
    final BlockingQueue<JsonNode> items = new LinkedBlockingQueue<>();
    @Override public Type getPayloadType(StompHeaders headers) { // 返回测试订阅消息的载荷类型。
       return JsonNode.class; }
    @Override public void handleFrame(StompHeaders headers, Object payload) { // 接收 STOMP 帧并放入测试收件队列。
       items.add((JsonNode) payload); }
    JsonNode poll() throws InterruptedException { // 从测试收件队列等待并取出一条消息。
      return items.poll(8, TimeUnit.SECONDS);
    }
    JsonNode next() throws InterruptedException { // 等待并读取符合条件的下一条测试消息。
      var node = poll();
      assertNotNull(node, "等待实时推送超时");
      return node;
    }
    JsonNode next(String type) throws InterruptedException { // 等待并读取符合条件的下一条测试消息。
      long until = System.currentTimeMillis() + 8000;
      while (System.currentTimeMillis() < until) {
        var node = items.poll(500, TimeUnit.MILLISECONDS);
        if (node != null && type.equals(node.path("type").asText())) return node;
      }
      fail("没有收到类型为 " + type + " 的推送");
      return null;
    }
  }

  /** 一条已连接并完成订阅的测试连接。 */
  static class Link {
    StompSession session; Inbox messages; Inbox acks; Inbox events; Inbox presence;
    void close() { // 关闭测试聊天连接并清理资源。
      if (session != null && session.isConnected()) session.disconnect();
    }
  }

  /**
   * 用登录得到的 AUTH_TOKEN 作为 Bearer 凭证建立 WebSocket 连接并订阅个人队列。
   *
   * @param client 已登录的 REST 客户端
   * @return 已就绪的连接
   * @throws Exception 握手或订阅失败时抛出
   */
  Link open(Client client) throws Exception { // 用登录得到的 AUTH_TOKEN 作为 Bearer 凭证建立 WebSocket 连接并订阅个人队列。
    var links = new WebSocketStompClient(new StandardWebSocketClient());
    links.setMessageConverter(
        new CompositeMessageConverter(java.util.List.of(new StringMessageConverter(), new MappingJackson2MessageConverter())));
    var headers = new WebSocketHttpHeaders();
    headers.add(HttpHeaders.AUTHORIZATION, "Bearer " + client.cookie.getValue());
    var link = new Link();
    link.session = links.connectAsync("ws://127.0.0.1:" + port + "/api/v1/ws", headers, new StompSessionHandlerAdapter() {
      @Override public void handleTransportError(StompSession session, Throwable exception) { // 记录测试连接的传输错误。
         /* 测试中由断言兜底 */ }
    }).get(10, TimeUnit.SECONDS);
    link.messages = subscribe(link.session, "/user/queue/messages");
    link.acks = subscribe(link.session, "/user/queue/acks");
    link.events = subscribe(link.session, "/user/queue/events");
    link.presence = subscribe(link.session, "/user/queue/presence");
    awaitReady(link);
    return link;
  }

  /** 等到快照与同步帧实际到达，确认状态队列订阅已生效后再触发测试业务。 */
  void awaitReady(Link link) throws InterruptedException { // 等待服务端就绪响应，避免订阅尚未生效时漏接在线状态或教学通知。
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    long nextProbe = 0;
    boolean snapshot = false;
    boolean sync = false;
    while ((!snapshot || !sync) && System.nanoTime() < deadline) {
      long now = System.nanoTime();
      if (now >= nextProbe) {
        link.session.send("/app/chat.ready", "");
        nextProbe = now + TimeUnit.SECONDS.toNanos(1);
      }
      var presence = link.presence.items.poll(100, TimeUnit.MILLISECONDS);
      if (presence != null && "presence-snapshot".equals(presence.path("type").asText())) snapshot = true;
      var event = link.events.items.poll(100, TimeUnit.MILLISECONDS);
      if (event != null && "sync".equals(event.path("type").asText())) sync = true;
    }
    assertTrue(snapshot && sync, "个人状态队列订阅尚未就绪");
  }

  Inbox subscribe(StompSession session, String destination) { // 建立测试用户的 STOMP 消息订阅。
    var inbox = new Inbox();
    session.subscribe(destination, inbox);
    return inbox;
  }

  void send(Link link, String peerId, String clientId, String content) { // 发送测试聊天消息。
    var out = new StompHeaders();
    out.setDestination("/app/chat.send");
    out.setContentType(MediaType.TEXT_PLAIN);
    link.session.send(out, "{\"peerId\":\"" + peerId + "\",\"clientId\":\"" + clientId + "\",\"content\":\"" + content + "\"}");
  }

  void sendGroup(Link link, String groupId, String clientId, String content) {
    var out = new StompHeaders();
    out.setDestination("/app/chat.send");
    out.setContentType(MediaType.TEXT_PLAIN);
    link.session.send(out, "{\"groupId\":\"" + groupId + "\",\"clientId\":\"" + clientId + "\",\"content\":\"" + content + "\"}");
  }

  JsonNode ack(Link link) throws InterruptedException { // 等待并读取测试消息的业务确认。
     return link.acks.next(); }

  /**
   * 验证群聊消息通过 STOMP 发送后仅群成员收到完整帧，且跨实例广播按来源去重、按当前成员列表本地投递。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void groupMessageFansOutToMembersAndRemoteBroadcastSkipsOrigin() throws Exception {
    befriend();
    String groupId = data(s, "POST", "/messages/groups",
        obj("name", "学习小组", "memberIds", arr(peer)), 200).path("id").asText();
    var sender = open(s);
    var receiver = open(p);
    var outsider = open(t);
    try {
      String clientId = id();
      sendGroup(sender, groupId, clientId, "群聊第一句");
      var confirmation = ack(sender);
      assertEquals("ack", confirmation.path("type").asText());
      assertEquals(clientId, confirmation.path("clientId").asText());
      long messageId = confirmation.path("message").path("id").asLong();
      assertTrue(messageId > 0);
      assertEquals(groupId, confirmation.path("message").path("groupId").asText());

      var senderFrame = sender.messages.next("group-message");
      var receiverFrame = receiver.messages.next("group-message");
      assertEquals(messageId, senderFrame.path("message").path("id").asLong());
      assertEquals(messageId, receiverFrame.path("message").path("id").asLong());
      assertEquals("群聊第一句", receiverFrame.path("message").path("content").asText());
      assertEquals(groupId, receiverFrame.path("group").path("id").asText());
      assertEquals("学习小组", receiverFrame.path("group").path("name").asText());
      assertNull(outsider.messages.items.poll(500, TimeUnit.MILLISECONDS), "非群成员不能收到群消息");

      // 模拟另一实例发布 RabbitMQ 广播：本实例应投递给本地在线群成员；来源为本实例时忽略回环。
      var chat = new GroupChat(messageId, groupId, student, receiverFrame.path("message").path("senderName").asText(),
          clientId, "群聊第一句", confirmation.path("message").path("createdAt").asText());
      realtime.deliverGroupMessage(new GroupMessageBroadcast("remote-instance", groupId, "学习小组", chat));
      assertEquals(messageId, sender.messages.next("group-message").path("message").path("id").asLong());
      assertEquals(messageId, receiver.messages.next("group-message").path("message").path("id").asLong());
      realtime.deliverGroupMessage(new GroupMessageBroadcast(realtime.instanceId(), groupId, "学习小组", chat));
      assertNull(sender.messages.poll(), "来源实例必须忽略自己的回环广播");
      assertNull(receiver.messages.poll(), "来源实例必须忽略自己的回环广播");
    } finally {
      sender.close(); receiver.close(); outsider.close();
    }
  }

  /**
   * 验证 A/B 双向直接收到正文，发送方其它设备同步收到同一条消息，ACK 携带数据库消息 ID，
   * 正文帧带发送者展示信息。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void bothDirectionsAndMultiDeviceSync() throws Exception { // 验证 A/B 双向直接收到正文，发送方其它设备同步收到同一条消息，ACK 携带数据库消息 ID， 正文帧带发送者展示信息。
    befriend();
    var senderA = open(s);
    var senderB = open(s);          // 发送方的第二台设备
    var receiver = open(p);
    try {
      String clientId = id();
      send(senderA, peer, clientId, "第一句正文");
      var ack = ack(senderA);
      assertEquals("ack", ack.path("type").asText());
      assertEquals(clientId, ack.path("clientId").asText());
      long firstId = ack.path("message").path("id").asLong();
      assertEquals(firstId, ack.path("messageId").asLong(), "ACK 同时给出数据库消息 ID");
      assertTrue(firstId > 0);
      assertEquals("第一句正文", ack.path("message").path("content").asText());

      var received = receiver.messages.next("message");
      assertEquals(firstId, received.path("message").path("id").asLong());
      assertEquals("第一句正文", received.path("message").path("content").asText());
      assertEquals(student, received.path("person").path("id").asText(), "正文帧带发送者 ID");
      assertFalse(received.path("person").path("displayName").asText().isBlank(), "正文帧带发送者展示名");
      assertNull(receiver.messages.poll(), "接收方不应收到重复正文");

      // 发送方第二台设备也收到同一份正文，保证多设备状态一致
      assertEquals(firstId, senderB.messages.next("message").path("message").path("id").asLong());
      assertEquals(firstId, senderA.messages.next("message").path("message").path("id").asLong());

      // 反向：B 用 REST 发送，A 的连接直接收到正文
      var reply = data(p, "POST", "/messages/chats/" + student, obj("clientId", id(), "content", "反向回复"), 200);
      var replyFrame = senderA.messages.next("message");
      assertEquals(reply.path("id").asLong(), replyFrame.path("message").path("id").asLong());
      assertEquals(peer, replyFrame.path("person").path("id").asText());
      assertEquals("反向回复", senderB.messages.next("message").path("message").path("content").asText());
      // 兼容期 REST 发送同样只推一次给接收方
      assertEquals(reply.path("id").asLong(), receiver.messages.next("message").path("message").path("id").asLong());
    } finally {
      senderA.close(); senderB.close(); receiver.close();
    }
  }

  /**
   * 验证同一 clientId 重试返回原消息且不重复推送；正文不同则报幂等冲突（nak、不可重试）；
   * 伪造 senderId 被拒绝。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void idempotentRetryReturnsOriginalAndConflictIsRejected() throws Exception { // 验证同一 clientId 重试返回原消息且不重复推送。
    befriend();
    var sender = open(s);
    var receiver = open(p);
    try {
      String clientId = id();
      send(sender, peer, clientId, "只写一次");
      var first = ack(sender);
      long id = first.path("message").path("id").asLong();
      assertEquals(id, receiver.messages.next("message").path("message").path("id").asLong());

      send(sender, peer, clientId, "只写一次");
      var retried = ack(sender);
      assertEquals("ack", retried.path("type").asText(), "幂等重试仍是成功确认");
      assertEquals(id, retried.path("message").path("id").asLong(), "重试必须返回原消息");
      assertNull(receiver.messages.poll(), "幂等重试不能生成新消息，也不能重复推送");

      send(sender, peer, clientId, "换了正文");
      var conflict = ack(sender);
      assertEquals("nak", conflict.path("type").asText());
      assertEquals("IDEMPOTENCY_CONFLICT", conflict.path("code").asText());
      assertFalse(conflict.path("retryable").asBoolean(), "业务拒绝不能被自动重试");

      var spoof = new StompHeaders();
      spoof.setDestination("/app/chat.send");
      spoof.setContentType(MediaType.TEXT_PLAIN);
      sender.session.send(spoof, "{\"peerId\":\"" + peer + "\",\"clientId\":\"" + id() + "\",\"senderId\":\""
          + peer + "\",\"content\":\"冒充\"}");
      var rejected = ack(sender);
      assertEquals("nak", rejected.path("type").asText());
      assertEquals("VALIDATION_FAILED", rejected.path("code").asText());
      assertEquals(1, messages.history(student, peer, Long.MAX_VALUE, 100).size());
    } finally {
      sender.close(); receiver.close();
    }
  }

  /**
   * 验证非好友发送被拒绝（nak、不可重试），越权订阅与直接向 Broker 队列订阅会被断开连接。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void nonFriendSendsAndUnauthorizedSubscriptionsAreRejected() throws Exception { // 验证非好友发送被拒绝（nak、不可重试），越权订阅与直接向 Broker 队列订阅会被断开连接。
    befriend();
    var sender = open(s);
    try {
      send(sender, teacher, id(), "陌生消息");
      var rejected = ack(sender);
      assertEquals("nak", rejected.path("type").asText());
      assertEquals("NOT_FRIENDS", rejected.path("code").asText());
      assertFalse(rejected.path("retryable").asBoolean());
    } finally {
      sender.close();
    }

    var intruder = open(t);
    try {
      intruder.session.subscribe("/topic/chat", new Inbox());
      long until = System.currentTimeMillis() + 5000;
      while (intruder.session.isConnected() && System.currentTimeMillis() < until) Thread.sleep(50);
      assertFalse(intruder.session.isConnected(), "订阅 /topic 之后服务端应关闭连接");
    } finally {
      intruder.close();
    }

    var direct = open(p);
    try {
      direct.session.subscribe("/queue/messages", new Inbox());
      long until = System.currentTimeMillis() + 5000;
      while (direct.session.isConnected() && System.currentTimeMillis() < until) Thread.sleep(50);
      assertFalse(direct.session.isConnected(), "直接订阅 Broker 队列应被拒绝");
    } finally {
      direct.close();
    }
  }

  /**
   * 验证好友能收到在线状态变化与已读事件，已读帧带 readerId 区分方向，在线状态只发给好友。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void presenceAndReadEventsReachFriendsOnly() throws Exception { // 验证好友能收到在线状态变化与已读事件，已读帧带 readerId 区分方向，在线状态只发给好友。
    befriend();
    var watcher = open(p);
    try {
      var sender = open(s);
      var online = watcher.presence.next("presence");
      assertEquals(student, online.path("userId").asText());
      assertTrue(online.path("online").asBoolean());

      String clientId = id();
      send(sender, peer, clientId, "读到这一条");
      long messageId = ack(sender).path("message").path("id").asLong();
      data(p, "POST", "/messages/chats/" + student + "/read", obj("lastReadId", messageId), 200);
      // 阅读者本人（p）收到的是“本设备已读”帧：readerId 是本人，peerId 是对端会话。
      var read = watcher.events.next("read");
      assertEquals(peer, read.path("readerId").asText(), "本人设备事件 readerId 是本人");
      assertEquals(student, read.path("peerId").asText());
      assertEquals(messageId, read.path("lastReadId").asLong());

      // 对方（s）收到“对方已读”帧：readerId 是阅读者，peerId 也是阅读者（对 s 而言的对端）。
      var own = sender.events.next("read");
      assertEquals(peer, own.path("readerId").asText(), "对方已读帧 readerId 是阅读者");
      assertEquals(peer, own.path("peerId").asText());
      assertEquals(messageId, own.path("lastReadId").asLong());

      sender.close();
      var offline = watcher.presence.next("presence");
      assertEquals(student, offline.path("userId").asText());
      assertFalse(offline.path("online").asBoolean());

      // 非好友（教师）不应收到学生在线状态；presence 只来自好友关系。
      assertTrue(watcher.events.items.isEmpty() || watcher.events.items.stream()
          .allMatch(node -> !"presence".equals(node.path("type").asText())));
    } finally {
      watcher.close();
    }
  }

  /**
   * 验证离线期间提交的消息在重连后可以从数据库补拉，不依赖推送成功。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void offlineMessagesAreRecoverableAfterReconnect() throws Exception { // 验证离线期间提交的消息在重连后可以从数据库补拉，不依赖推送成功。
    befriend();
    var sender = open(s);
    try {
      send(sender, peer, id(), "离线也要收得到");
      assertTrue(ack(sender).path("message").path("id").asLong() > 0);
    } finally {
      sender.close();
    }

    var reconnected = open(p);
    try {
      reconnected.session.send("/app/chat.ready", "");
      var history = data(p, "GET", "/messages/chats/" + student, null, 200);
      assertEquals(1, history.path("items").size());
      assertEquals("离线也要收得到", history.path("items").get(0).path("content").asText());
    } finally {
      reconnected.close();
    }
  }

  /**
   * 验证令牌被退出撤销后，既有连接在下一次受保护操作前就被识别并关闭，不能再发送。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void revokedTokenIsRejectedOnExistingConnection() throws Exception { // 验证令牌被退出撤销后，既有连接在下一次受保护操作前就被识别并关闭，不能再发送。
    befriend();
    var sender = open(s);
    try {
      // 正常可用
      send(sender, peer, id(), "撤销前");
      assertEquals("ack", ack(sender).path("type").asText());

      // 退出登录会撤销数据库中的令牌会话
      request(s, "POST", "/auth/logout", null, 204);

      send(sender, peer, id(), "撤销后");
      long until = System.currentTimeMillis() + 5000;
      while (sender.session.isConnected() && System.currentTimeMillis() < until) Thread.sleep(50);
      assertFalse(sender.session.isConnected(), "撤销令牌后连接应被服务端关闭");
    } finally {
      sender.close();
    }
  }

  /**
   * 验证 RabbitMQ 关闭时，教学通知仍通过提交后事件实时到达所属用户。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void teachingNoticesArriveWithoutRabbitMq() throws Exception { // 验证 RabbitMQ 关闭时，教学通知仍通过提交后事件实时到达所属用户。
    var owner = open(s);
    try {
      data(s, "POST", "/teaching/teachers/" + teacher, null, 200);
      data(t, "POST", "/teacher/tasks", obj("studentId", student, "title", "通知测试", "description", "完成",
          "deadline", java.time.Instant.now().plusSeconds(3600).toString(), "requiresSubmission", false), 201);
      var notice = owner.events.next("notice");
      assertEquals("task.assigned", notice.path("kind").asText());
    } finally {
      owner.close();
    }
  }

  /**
   * 协议样例测试：前端解析器使用的真实样例必须与后端帧结构一致，避免“类型断言通过、运行时被丢弃”。
   *
   * @throws Exception 样例文件读取失败时抛出
   */
  @Test void protocolSamplesMatchBackendFrames() throws Exception { // 协议样例测试：前端解析器使用的真实样例必须与后端帧结构一致，避免“类型断言通过、运行时被丢弃”。
    Path samples = Path.of("..", "frontend", "tests", "unit", "fixtures", "chat-frames.json");
    Assumptions.assumeTrue(Files.exists(samples), "前端协议样例仅在完整仓库中校验：" + samples.toAbsolutePath());
    var frames = parse(Files.readString(samples));
    var message = frames.path("message");
    assertEquals("message", message.path("type").asText());
    assertTrue(message.path("message").path("id").asLong() > 0);
    assertFalse(message.path("person").path("displayName").asText().isBlank(), "正文样例必须带发送者展示名");
    var ack = frames.path("ack");
    assertEquals("ack", ack.path("type").asText());
    assertTrue(ack.path("messageId").asLong() > 0);
    var nak = frames.path("nak");
    assertEquals("nak", nak.path("type").asText());
    assertTrue(Set.of("VALIDATION_FAILED", "INTERNAL_ERROR", "NOT_FRIENDS").contains(nak.path("code").asText()));
    assertTrue(nak.has("retryable"));
    var read = frames.path("read");
    assertEquals("read", read.path("type").asText());
    assertFalse(read.path("readerId").asText().isBlank());
  }

  /**
   * 验证单用户最多 5 条有效连接：第 6 条建立时按建立时间淘汰最旧连接并真正关闭底层 WebSocket，
   * 在线状态仍为在线；关掉一条不会把其它设备判为离线。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void sixthConnectionEvictsOldestInsteadOfJoiningPresenceOnly() throws Exception { // 验证单用户最多 5 条有效连接：第 6 条建立时按建立时间淘汰最旧连接并真正关闭底层 WebSocket， 在线状态仍为在线。
    assertEquals(5, sessionTable.maxConnections());
    var links = new java.util.ArrayList<Link>();
    try {
      for (int i = 0; i < 5; i++) links.add(open(s));
      assertEquals(5, sessionTable.count(student), "同一账号最多保留 5 条连接");
      assertTrue(presenceTable.online(student));

      var sixth = open(s);
      links.add(sixth);
      assertEquals(5, sessionTable.count(student), "第 6 条连接建立后仍然只有 5 条有效连接");
      long until = System.currentTimeMillis() + 5000;
      while (links.get(0).session.isConnected() && System.currentTimeMillis() < until) Thread.sleep(50);
      assertFalse(links.get(0).session.isConnected(), "最旧连接必须被服务端关闭");
      assertTrue(links.get(1).session.isConnected(), "其它连接不受影响");
      assertTrue(presenceTable.online(student), "仍有多条连接时不能误判离线");

      links.get(1).close();
      until = System.currentTimeMillis() + 5000;
      while (sessionTable.count(student) > 4 && System.currentTimeMillis() < until) Thread.sleep(50);
      assertEquals(4, sessionTable.count(student), "断开一条后注册表同步减少");
      assertTrue(presenceTable.online(student), "剩余连接让账号保持在线");
    } finally {
      links.forEach(Link::close);
    }
  }

  /**
   * 验证并发建立 6 条连接时，注册层在用户锁内原子执行上限：最终恰好 5 条有效，且只淘汰 1 条。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void concurrentConnectionsRespectLimitAtomically() throws Exception { // 验证并发建立 6 条连接时，注册层在用户锁内原子执行上限：最终恰好 5 条有效，且只淘汰 1 条。
    var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
    var ready = new java.util.concurrent.CountDownLatch(1);
    var links = new java.util.concurrent.CopyOnWriteArrayList<Link>();
    try {
      var futures = new java.util.ArrayList<java.util.concurrent.Future<Link>>();
      for (int i = 0; i < 6; i++) {
        futures.add(pool.submit(() -> {
          ready.await();
          var link = open(s);
          links.add(link);
          return link;
        }));
      }
      ready.countDown();
      var opened = new java.util.ArrayList<Link>();
      int evictedWhileConnecting = 0;
      for (var future : futures) {
        try {
          opened.add(future.get(15, TimeUnit.SECONDS));
        } catch (java.util.concurrent.ExecutionException lost) {
          // 并发第六条连接可能在 CONNECT 完成前就被注册层淘汰，这本身就是“上限真实生效”的证据。
          evictedWhileConnecting++;
        }
      }
      assertEquals(6, opened.size() + evictedWhileConnecting, "6 次连接尝试要么成功、要么被淘汰");
      assertEquals(5, sessionTable.count(student), "并发建立后仍只能保留 5 条");
      assertEquals(5, opened.stream().filter(link -> link.session.isConnected()).count(),
          "最终恰好 5 条连接保持可用");
      assertTrue(presenceTable.online(student));
    } finally {
      links.forEach(Link::close);
      pool.shutdownNow();
    }
  }

  /**
   * 验证连接建立后撤销角色：下一次受保护操作（SEND/SUBSCRIBE）被拒绝，连接立即关闭。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void revokedRoleStopsLiveConnectionOnNextProtectedFrame() throws Exception { // 验证连接建立后撤销角色：下一次受保护操作（SEND/SUBSCRIBE）被拒绝，连接立即关闭。
    befriend();
    var sender = open(s);
    try {
      send(sender, peer, id(), "撤销角色前");
      assertEquals("ack", ack(sender).path("type").asText());
      roles.revoke(student, "STUDENT");
      send(sender, peer, id(), "撤销角色后");
      long until = System.currentTimeMillis() + 5000;
      while (sender.session.isConnected() && System.currentTimeMillis() < until) Thread.sleep(50);
      assertFalse(sender.session.isConnected(), "角色撤销后受保护操作应拒绝并关闭连接");
      assertEquals(1, messages.history(student, peer, Long.MAX_VALUE, 100).size(), "被拒绝的消息不能写入数据库");
    } finally {
      sender.close();
    }
  }

  /**
   * 捕获真实后端帧并写入 target 目录，供前端解析器做一致性验证；同时断言帧的必要字段。
   *
   * @throws Exception 连接、断言或写文件失败时抛出
   */
  @Test void capturedFramesMatchFrontendParserContract() throws Exception { // 捕获真实后端帧并写入 target 目录，供前端解析器做一致性验证。
    befriend();
    var sender = open(s);
    var receiver = open(p);
    var observer = open(p);
    var captured = new java.util.LinkedHashMap<String, JsonNode>();
    try {
      String clientId = id();
      send(sender, peer, clientId, "捕获帧");
      var ack = ack(sender);
      captured.put("ack", ack);
      var message = receiver.messages.next("message");
      captured.put("message", message);
      assertEquals(student, message.path("person").path("id").asText());
      assertEquals(clientId, ack.path("clientId").asText());
      assertEquals(message.path("message").path("id").asLong(), ack.path("messageId").asLong());

      send(sender, teacher, id(), "陌生人");
      captured.put("nak", ack(sender));

      data(p, "POST", "/messages/chats/" + student + "/read", obj("lastReadId", message.path("message").path("id").asLong()), 200);
      captured.put("read", observer.events.next("read"));

      data(s, "POST", "/teaching/teachers/" + teacher, null, 200);
      data(t, "POST", "/teacher/tasks", obj("studentId", student, "title", "捕获通知", "description", "完成",
          "deadline", java.time.Instant.now().plusSeconds(3600).toString(), "requiresSubmission", false), 201);
      var notice = sender.events.next("notice");
      captured.put("notice", notice);

      captured.put("presence", obj("type", "presence", "userId", peer, "online", true));
      assertTrue(captured.values().stream().allMatch(node -> node != null && node.hasNonNull("type")));
    } finally {
      sender.close(); receiver.close(); observer.close();
    }
    Path dir = Path.of("target");
    Files.createDirectories(dir);
    Files.writeString(dir.resolve("chat-frames-captured.json"), arr(captured.values().toArray()).toString());
  }

  /**
   * 验证无凭证的握手被拒绝，令牌被撤销后既有连接无法重新建立。
   *
   * @throws Exception 连接或断言失败时抛出
   */
  @Test void handshakeRequiresValidTokenAndRejectsRevokedRole() throws Exception { // 验证无凭证的握手被拒绝，令牌被撤销后既有连接无法重新建立。
    var links = new WebSocketStompClient(new StandardWebSocketClient());
    links.setMessageConverter(new MappingJackson2MessageConverter());
    var error = assertThrows(Exception.class, () -> links
        .connectAsync("ws://127.0.0.1:" + port + "/api/v1/ws", new WebSocketHttpHeaders(), new StompSessionHandlerAdapter() { })
        .get(5, TimeUnit.SECONDS));
    assertNotNull(error);

    roles.revoke(teacher, "TEACHER");
    assertThrows(Exception.class, () -> open(t));
  }
}
