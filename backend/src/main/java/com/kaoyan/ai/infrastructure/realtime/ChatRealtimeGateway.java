/**
 * 文件说明：站内消息实时网关：把“事务已提交”的业务结果按接收人推送到个人队列。
 */
package com.kaoyan.ai.infrastructure.realtime;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.event.dto.GroupMessageBroadcast;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.Chat;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.GroupChat;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.Person;
import com.kaoyan.ai.mapper.messaging.MessagingMapper;
import com.kaoyan.ai.service.messaging.MessagingSignals;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 推送与多实例广播
 * 站内消息实时网关：把“事务已提交”的业务结果按接收人推送到个人队列。
 * <p>推送内容直接包含消息正文，客户端不再需要“收到变更 → 再查一遍”；ACK 只代表业务层已受理并提交，
 * 与“接收端已收到”是两个概念。业务事件全部以 {@link TransactionPhase#AFTER_COMMIT} 消费，回滚时不会推送成功事件。</p>
 * <p>目的地约定：正文 /user/queue/messages，业务确认 /user/queue/acks，其他状态 /user/queue/events，
 * 在线状态 /user/queue/presence。这些目的地只对本人可见，由入站拦截器限制订阅。</p>
 */
@Component
public class ChatRealtimeGateway {
  private static final Logger log = LoggerFactory.getLogger(ChatRealtimeGateway.class);

  /** 消息正文队列。 */
  public static final String MESSAGES = "/queue/messages";
  /** 业务确认队列；ACK 丢失时客户端用原 clientId 重试。 */
  public static final String ACKS = "/queue/acks";
  /** 已读、好友、通知、同步等状态事件队列。 */
  public static final String EVENTS = "/queue/events";
  /** 好友在线状态队列；与当前用户自身连接状态分开发送。 */
  public static final String PRESENCE = "/queue/presence";

  /** 业务拒绝类错误码：前端保留失败消息但不再自动重试。 */
  private static final java.util.Set<String> NON_RETRYABLE = java.util.Set.of(
      "VALIDATION_FAILED", "IDEMPOTENCY_CONFLICT", "NOT_FRIENDS", "PEER_NOT_FOUND", "FORBIDDEN",
      "ROLE_NOT_ASSIGNED", "UNAUTHENTICATED");

  private final SimpMessagingTemplate ws;
  private final MessagingMapper db;
  private final ChatPresence presence;
  private final ChatSessions sessions;
  /** 当前实例唯一标识，用于跨实例群聊广播回环去重；每次进程启动生成。 */
  private final String instanceId = UUID.randomUUID().toString();

  /**
   * @param ws STOMP 消息模板
   * @param db 用于读取好友列表的持久化访问组件
   * @param presence 在线状态
   * @param sessions 本地连接注册表，用于广播同步与快照
   */
  // 步骤 1：保存推送模板、数据库访问、在线状态和连接表。
  public ChatRealtimeGateway(SimpMessagingTemplate ws, MessagingMapper db, ChatPresence presence,
      ChatSessions sessions) { // 初始化ChatRealtimeGateway，保存依赖或初始数据。
    this.ws = ws;
    this.db = db;
    this.presence = presence;
    this.sessions = sessions;
    // 连接真正移除时统一清理在线状态，避免拦截器与传输层各自清理导致重复事件。
    // 步骤 2：注册“连接真正移除”回调，统一在这里清在线状态，避免拦截器和传输层各清一遍、推出重复的上下线事件。
    this.sessions.onDetach(connection -> presence.leave(connection.userId(), connection.connectionId()));
  }

  /**
   * 消息提交成功后推送给接收方与发送方的其它连接；同一用户的所有设备都会收到同一份正文。
   *
   * @param signal 已提交的消息
   */
  // 步骤 3：消息事务提交后才推送（回滚不会推出“已发送”）；同一条正文推给接收方，也推给发送方的其它设备。
  // 【答辩】实时推送出口：事务提交后才推 /user/queue/messages；ACK 只代表服务端已提交数据库，不代表对方已读。
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onMessageSent(MessagingSignals.MessageSent signal) { // 消息提交成功后推送给接收方与发送方的其它连接。
    Chat message = signal.message();
    // 正文帧里的 person 是“该帧接收方视角的对方资料”：接收方看到发送者，发送方看到接收者。
    // 发送方首次建会话需要对方展示名；接收方第一次收到该发送者时也要能直接补会话摘要。
    // 步骤 4：查双方展示名：接收方看到发送者、发送方看到接收者，客户端第一次收到消息就能直接建会话。
    var senderPerson = person(message.senderId());
    var recipientPerson = person(message.recipientId());

    // 步骤 5：正文走个人队列 /user/queue/messages，只有本人和本人其它设备收得到。
    send(message.recipientId(), MESSAGES, obj("type", "message", "message", message, "person", senderPerson));
    send(message.senderId(), MESSAGES, obj("type", "message", "message", message, "person", recipientPerson));
  }

  /**
   * 当前实例标识，跨实例群聊广播携带并据此跳过本实例自己发出的回环消息。
   *
   * @return 当前实例唯一 ID
   */
  public String instanceId() {
    return instanceId;
  }

  /**
   * 群聊消息提交后先推送给本实例上的群成员连接；跨实例投递由广播监听器完成。
   *
   * @param signal 已提交的群聊消息信号
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onGroupMessageSent(MessagingSignals.GroupMessageSent signal) {
    deliverGroupMessage(signal.groupId(), signal.groupName(), signal.message());
  }

  /**
   * 跨实例收到群聊广播后调用：若来源不是本实例则推送给本机在线的当前群成员。
   *
   * @param broadcast 跨实例群聊广播
   */
  public void deliverGroupMessage(GroupMessageBroadcast broadcast) {
    if (broadcast == null || instanceId.equals(broadcast.origin())) return;
    deliverGroupMessage(broadcast.groupId(), broadcast.groupName(), broadcast.message());
  }

  /**
   * 把一条已提交的群聊消息只推给连接在本实例上的当前群成员。
   * <p>成员列表每次从数据库实时读取，避免群成员变化后继续向已离群用户推送；离线成员不建立服务端离线队列，
   * 上线后通过历史接口补拉。</p>
   *
   * @param groupId 群聊 ID
   * @param groupName 群名称
   * @param message 已提交的群聊消息
   */
  private void deliverGroupMessage(String groupId, String groupName, GroupChat message) {
    if (groupId == null || message == null) return;
    List<String> members;
    try {
      members = db.groupMemberIds(groupId);
    } catch (RuntimeException error) {
      log.warn("群成员读取失败，跳过本次群聊推送：{}", error.getMessage());
      return;
    }
    if (members == null || members.isEmpty() || !members.contains(message.senderId())) return;
    JsonNode frame = obj("type", "group-message", "message", message,
        "group", obj("id", groupId, "name", groupName));
    for (String member : members) {
      if (sessions.count(member) > 0) send(member, MESSAGES, frame);
    }
  }

/**
   * 已读位置推进后通知对端；双方各自看到“对方读到哪一条”。
   * <p>帧里显式带 readerId：接收方据此区分“我（本人）在其它设备读到这里”与“对方已读到这里”，
   * 不再靠 peerId 的方向猜测。</p>
   *
   * @param signal 已读信号
   */
  // 步骤 6：已读位置推进后，给对端和本人其它设备各推一条 read 事件；帧里带 readerId，客户端不用靠方向去猜。
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onRead(MessagingSignals.Read signal) { // 已读位置推进后通知对端。
    send(signal.peerId(), EVENTS,
        obj("type", "read", "readerId", signal.readerId(), "peerId", signal.readerId(), "lastReadId", signal.lastReadId()));
    send(signal.readerId(), EVENTS,
        obj("type", "read", "readerId", signal.readerId(), "peerId", signal.peerId(), "lastReadId", signal.lastReadId()));
  }

  /**
   * 好友关系变化后通知双方刷新列表与聊天入口。
   *
   * @param signal 好友信号
   */
  // 步骤 7：好友关系变化后只通知当事人，让列表和聊天入口刷新。
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onFriend(MessagingSignals.Friend signal) { // 好友关系变化后通知双方刷新列表与聊天入口。
    send(signal.userId(), EVENTS, obj("type", "friend", "peerId", signal.peerId(), "action", signal.action()));
  }

  /**
   * 教学通知变化后通知所属用户刷新未读数。
   *
   * @param signal 通知信号
   */
  // 步骤 8：教学通知变化后只带 ID 和类型通知所属用户，让客户端自己去刷新未读数。
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onNotice(MessagingSignals.Notice signal) { // 教学通知变化后通知所属用户刷新未读数。
    send(signal.ownerId(), EVENTS, obj("type", "notice", "id", signal.id(), "kind", signal.kind()));
  }

  /**
   * 在线状态翻转后只通知好友，非好友无法得知任何状态。
   *
   * @param signal 在线状态信号
   */
  // 步骤 9：在线状态翻转时只推给好友，非好友拿不到任何状态。
  @EventListener
  public void onPresence(ChatSignals.PresenceChanged signal) { // 在线状态翻转后只通知好友，非好友无法得知任何状态。
    // 步骤 10：逐个好友判断：只有连在本实例上的才推，内存 Broker 管不到别的实例。
    for (Person friend : safeFriends(signal.userId())) {
      if (sessions.count(friend.id()) == 0) continue;
      send(friend.id(), PRESENCE, obj("type", "presence", "userId", signal.userId(), "online", signal.online()));
    }
  }

  /**
   * 在客户端完成订阅后下发好友在线快照与本人连接数，并触发一次补拉信号。
   * <p>“本人连接状态”与“好友在线状态”分成两条消息，客户端分别维护；快照必须等订阅建立之后再发，
   * 否则消息会因为没有订阅者而丢失。</p>
   *
   * @param userId 用户 ID
   */
  // 步骤 11：客户端订阅完并发来 ready 之后调用：补一份好友在线快照、汇报本人连接数，再让客户端补拉一次消息。
  public void snapshot(String userId) { // 在客户端完成订阅后下发好友在线快照与本人连接数，并触发一次补拉信号。
    var items = new ArrayList<JsonNode>();
    for (Person friend : safeFriends(userId)) items.add(obj("userId", friend.id(), "online", presence.online(friend.id())));
    send(userId, PRESENCE, obj("type", "presence-snapshot", "items", items));
    send(userId, PRESENCE, obj("type", "connection", "connections", sessions.count(userId)));
    send(userId, EVENTS, obj("type", "sync"));
  }

  /**
   * 跨实例广播：本实例所有连接收到“需要同步”的轻量信号，由客户端按需补拉。
   */
  // 步骤 12：给本实例所有在线用户各发一条轻量 sync 信号（按用户去重）。跨实例只广播“要同步”这个动作，不搬正文——正文一律由客户端按数据库补拉，避免两套数据源打架。
  public void broadcastSync() { // 跨实例广播：本实例所有连接收到“需要同步”的轻量信号，由客户端按需补拉。
    var seen = new java.util.HashSet<String>();
    for (var connection : sessions.all())
      if (seen.add(connection.userId())) send(connection.userId(), EVENTS, obj("type", "sync"));
  }

  /**
   * MQ 恢复后向本实例所有已连接的聊天用户补发一次同步信号。
   *
   * <p>与普通 sync 的区别只在 {@code reason} 字段：客户端据此知道断线期间可能漏了消息，
   * 需要完整补拉（会话摘要、未读、打开会话的历史），而普通 sync 只做常规合并。
   * 是否发送由调用方按“本实例消费者已恢复”判定，且每次断线只发一次。
   */
  // 步骤 13：MQ 恢复后补一次 sync，多带 reason=mq-recovered：告诉客户端断线期间可能漏了消息，要完整补拉，而不只是常规合并。
  public void broadcastRecovery() { // MQ 恢复后向本实例所有已连接的聊天用户补发一次同步信号。
    var seen = new java.util.HashSet<String>();
    for (var connection : sessions.all())
      if (seen.add(connection.userId())) send(connection.userId(), EVENTS, obj("type", "sync", "reason", "mq-recovered"));
  }

  /**
   * 指定用户的所有本实例连接收到同步信号。
   *
   * @param userId 用户 ID
   */
  // 步骤 14：别的实例收到 MQ 广播后调它，只给连在本实例上的这个用户发 sync；消息本身靠客户端补拉。
  public void deliverToUser(String userId) { // 指定用户的所有本实例连接收到同步信号。
     send(userId, EVENTS, obj("type", "sync")); }

  /**
   * 推送业务成功确认。只代表“服务端已提交数据库”，不代表接收端已收到；
   * 帧里同时带数据库消息 ID（{@code messageId}）与完整正文，客户端据此落库、去重和重试。
   */
  // 步骤 15：业务成功确认：带 clientId 让客户端对上待发消息，带数据库 ID 和完整正文供落库去重。只代表服务端已提交，不代表对方已收到。
  public void ack(String userId, String clientId, JsonNode message) { // 推送业务成功确认。
    send(userId, ACKS, obj("type", "ack", "clientId", clientId,
        "messageId", message == null ? null : message.path("id"), "message", message));
  }

  /**
   * 推送业务失败确认（{@code type=nak}），携带稳定错误码、说明与是否可重试。
   * <p>可重试错误（网络、锁冲突、内部错误）前端保留待发消息并用原 clientId 重试；
   * 业务拒绝（校验失败、幂等冲突、非好友、权限变化）保留消息但标记为不可重试，避免无意义重发。</p>
   */
  // 步骤 16：业务失败确认：带稳定错误码和 retryable；业务拒绝标记不可重试，网络/内部错误保留原 clientId 重试。
  public void nak(String userId, String clientId, String code, String message) { // 推送业务失败确认（type=nak），携带稳定错误码、说明与是否可重试。
    send(userId, ACKS, obj("type", "nak", "clientId", clientId, "code", code, "message", message,
        "retryable", retryable(code)));
  }

  /** 当前结论下可重试的错误码；其余一律视为业务拒绝。 */
  // 步骤 17：只有清单里的错误码算“重试也没用”，其它一律允许重试。
  public static boolean retryable(String code) { // 当前结论下可重试的错误码。
    return !NON_RETRYABLE.contains(code);
  }

  /** 发送者展示信息；查询失败时退回只带 ID，接收方仍能建立会话。 */
  // 步骤 18：查展示名；查不到或查询失败就退回只带 ID，不能让一次查询失败把整条推送搞挂。
  private JsonNode person(String userId) { // 发送者展示信息。
    try {
      Person person = db.person(userId);
      return person == null ? obj("id", userId, "displayName", null) : obj("id", person.id(), "displayName", person.displayName());
    } catch (RuntimeException error) {
      log.warn("发送者展示信息读取失败：{}", error.getMessage());
      return obj("id", userId, "displayName", null);
    }
  }

  /** 好友 ID 列表；查询失败时返回空列表，实时通道不应因好友查询失败而抛错。 */
  // 步骤 19：查好友列表；失败按空列表处理，实时通道不该因为好友查询失败而抛错。
  private List<Person> safeFriends(String userId) { // 好友 ID 列表。
    try {
      var friends = db.friendsOf(userId);
      return friends == null ? List.of() : friends;
    } catch (RuntimeException error) {
      log.warn("好友列表读取失败，跳过本次状态推送：{}", error.getMessage());
      return List.of();
    }
  }

  // 步骤 20：统一推送出口：用户 ID 为空直接跳过，推送异常只记日志——消息已经在数据库里，客户端重连后会补拉。
  private void send(String userId, String destination, JsonNode payload) { // 向指定用户推送实时聊天事件。
    if (userId == null || userId.isBlank()) return;
    try {
      ws.convertAndSendToUser(userId, destination, payload);
    } catch (RuntimeException error) {
      // 推送失败不影响业务提交：客户端重连后按数据库补拉。
      log.warn("实时推送失败({})：{}", destination, error.getMessage());
    }
  }

  /** 供调试与健康检查使用：用户在线好友的快照。 */
  // 步骤 21：调试与健康检查用的在线快照，不参与推送流程。
  public Map<String, Boolean> friends(String userId) { // 供调试与健康检查使用：用户在线好友的快照。
    var result = new LinkedHashMap<String, Boolean>();
    for (Person friend : safeFriends(userId)) result.put(friend.id(), presence.online(friend.id()));
    return result;
  }
}
