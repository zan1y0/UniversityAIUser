/**
 * 文件说明：站内消息业务服务，处理好友验证、聊天、会话、未读状态和教学通知，并按用户限制访问。
 */
package com.kaoyan.ai.service.messaging.impl;

import com.kaoyan.ai.service.messaging.MessagingService;
import com.kaoyan.ai.service.messaging.MessagingSignals;

import com.kaoyan.ai.model.messaging.bo.SendOutcome;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.*;
import com.kaoyan.ai.mapper.messaging.MessagingMapper;
import com.kaoyan.ai.security.crypto.FieldCipher;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 站内消息业务服务，处理好友验证、聊天、会话、未读状态和教学通知，并按用户限制访问。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code MessagingMapper db}。</p>
 */
@Service("messagingService")
public class MessagingServiceImpl implements MessagingService {
  private final MessagingMapper db;
  private final ApplicationEventPublisher events;
  private final FieldCipher cipher;
  /**
   * 创建MessagingService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param events 领域信号发布器；实时通道只在事务提交后消费，回滚不会推送成功事件
   * @param cipher 敏感文本字段加解密组件，落库前加密、返回前解密
   */
  public MessagingServiceImpl(MessagingMapper db, ApplicationEventPublisher events, FieldCipher cipher) { // 初始化MessagingService，保存依赖或初始数据。
    this.db = db;
    this.events = events;
    this.cipher = cipher;
  }
  /**
   * 生成消息业务输入错误，供字段校验及非法操作统一返回。
   *
   * @param valid 已通过输入或结果校验的数据
   * @param message 对外或日志使用的错误说明
   */
  private void invalid(boolean valid, String message) { // 生成消息业务输入错误，供字段校验及非法操作统一返回。
    if (!valid) throw new ApiException(422, "VALIDATION_FAILED", message);
  }
  /**
   * 读取并校验消息字段的文本类型、长度和必填条件。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param field 待读取或校验的字段名
   * @param max 允许的最大值或长度
   * @param required 该字段是否必填
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String text(JsonNode body, String field, int max, boolean required) { // 读取并校验消息字段的文本类型、长度和必填条件。
    invalid(body.path(field).isTextual() || (!required && !body.has(field)), "字段格式不正确：" + field);
    String value = body.path(field).asText("").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim();
    invalid(value.length() <= max && (!required || !value.isEmpty()), "请输入有效内容：" + field + "，最多" + max + "字");
    return value;
  }
  /**
   * 按固定顺序锁定两个用户，减少并发好友和聊天操作的锁顺序冲突。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param requireEnabled 是否要求目标账号处于可用状态
   * @return 处理得到的 {@code String[]} 对象，供调用链后续步骤使用
   */
  private String[] lockPair(String user, String peer, boolean requireEnabled) { // 按固定顺序锁定两个用户，减少并发好友和聊天操作的锁顺序冲突。
    invalid(!user.equals(peer), "不能对自己执行此操作");
    var pair = new String[] {user, peer}; Arrays.sort(pair);
    for (String id : pair) if (db.lockUser(id) == null) throw ApiException.missing();
    if (requireEnabled && db.person(peer) == null) throw ApiException.missing();
    return pair;
  }
  /**
   * 检查两个用户是否已有好友关系，或返回当前用户好友列表，具体由参数重载区分。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean friends(String user, String peer) { // 检查两个用户是否已有好友关系，或返回当前用户好友列表，具体由参数重载区分。
    return user.compareTo(peer) < 0 ? db.friends(user, peer) > 0 : db.friends(peer, user) > 0;
  }
  /**
   * 汇总当前用户未读聊天、未读通知和好友请求等概览状态。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode overview(String user) { // 汇总当前用户未读聊天、未读通知和好友请求等概览状态。
    long chats = db.unreadChats(user) + db.unreadGroupChats(user),
        notices = db.unreadNotices(user), requests = db.pending(user);
    String revision = db.latestChat(user) + ":" + db.latestGroupChat(user) + ":" + db.latestNotice(user)
        + ":" + db.requestRevision(user) + ":" + db.readRevision(user) + ":"
        + db.friendsOf(user).stream().map(Person::id).sorted().toList()
        + ":" + chats + ":" + notices + ":" + requests;
    return obj("unreadChats", chats, "unreadNotices", notices, "pendingRequests", requests, "revision", revision);
  }
  /**
   * 按输入检索可联系账号，限制结果范围并避免返回邮箱等不应展示的信息。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param query 查询条件或查询参数 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode search(String user, String query) { // 按输入检索可联系账号，限制结果范围并避免返回邮箱等不应展示的信息。
    String q = query.trim().toLowerCase(Locale.ROOT);
    invalid(q.length() >= 3 && q.length() <= 254, "请输入完整的用户 ID 或邮箱");
    return obj("items", db.search(user, q).stream().map(p -> obj("id", p.id(), "displayName", p.displayName(),
        "friend", friends(user, p.id()))).toList());
  }
  /**
   * 检查两个用户是否已有好友关系，或返回当前用户好友列表，具体由参数重载区分。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode friends(String user) { // 检查两个用户是否已有好友关系，或返回当前用户好友列表，具体由参数重载区分。
     return obj("items", db.friendsOf(user)); }
  /**
   * 读取当前用户相关的好友请求及状态。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode requests(String user) { // 读取当前用户相关的好友请求及状态。
     return obj("items", db.requests(user).stream().map(this::decoded).toList()); }

  /**
   * 校验接收者及留言，在用户配对锁内创建或重新发起好友申请。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode apply(String user, JsonNode body) { // 校验接收者及留言，在用户配对锁内创建或重新发起好友申请。
    String peer = text(body, "userId", 36, true), greeting = text(body, "greeting", 200, false);
    var pair = lockPair(user, peer, true);
    if (friends(user, peer)) throw ApiException.state("你们已经是好友");
    var previous = db.pairRequest(pair[0], pair[1]);
    if (previous != null && previous.status().equals("pending")) {
      if (previous.senderId().equals(user)) return obj("id", previous.id());
      throw ApiException.state("对方已向你发出申请，请在新的朋友中处理");
    }
    String request = id();
    String storedGreeting = cipher.encrypt(greeting);
    if (previous == null) db.insertRequest(request, pair[0], pair[1], user, peer, storedGreeting, now());
    else db.renewRequest(request, pair[0], pair[1], user, peer, storedGreeting, now());
    events.publishEvent(new MessagingSignals.Friend(user, peer, "request"));
    events.publishEvent(new MessagingSignals.Friend(peer, user, "request"));
    return obj("id", request);
  }
  /**
   * 仅允许接收方处理待确认好友请求，接受时建立好友关系并保存请求状态。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode respond(String user, String id, JsonNode body) { // 仅允许接收方处理待确认好友请求，接受时建立好友关系并保存请求状态。
    invalid(body.path("accept").isBoolean(), "accept 必须是布尔值");
    var request = db.request(id);
    if (request == null || !request.recipientId().equals(user)) throw ApiException.missing();
    var pair = lockPair(user, request.senderId(), body.path("accept").asBoolean());
    request = db.request(id);
    if (request == null || !request.status().equals("pending")) throw ApiException.state("好友申请已经处理，请刷新");
    boolean accept = body.path("accept").asBoolean();
    if (accept && !friends(user, request.senderId())) db.addFriend(pair[0], pair[1], now());
    db.respond(id, accept ? "accepted" : "rejected", now());
    String action = accept ? "accepted" : "rejected";
    events.publishEvent(new MessagingSignals.Friend(user, request.senderId(), action));
    events.publishEvent(new MessagingSignals.Friend(request.senderId(), user, action));
    return obj("id", id);
  }
  /**
   * 在配对锁内移除好友关系，并清空双方之间的聊天记录和已读游标。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode removeFriend(String user, String peer) { // 在配对锁内移除好友关系，并清空双方之间的聊天记录和已读游标。
    var pair = lockPair(user, peer, false);
    db.removeChatRecords(user, peer);
    db.removeReadPositions(user, peer);
    db.removeFriend(pair[0], pair[1]);
    events.publishEvent(new MessagingSignals.Friend(user, peer, "removed"));
    events.publishEvent(new MessagingSignals.Friend(peer, user, "removed"));
    return obj("id", peer);
  }
  /**
   * 返回当前用户的会话摘要及未读数量。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode conversations(String user) { // 返回当前用户的会话摘要及未读数量。
     return obj("items", db.conversations(user).stream().map(this::decoded).toList()); }
  /**
   * 按双方身份、消息游标和条数上限读取聊天历史，阻止跨会话读取。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode history(String user, String peer, long before, int limit) { // 按双方身份、消息游标和条数上限读取聊天历史，阻止跨会话读取。
    int size = pageSize(limit); invalid(before > 0, "历史消息游标无效");
    // 仅允许在好友关系中查看历史，删除好友时已同步清空双方聊天记录。
    var rows = db.history(user, peer, before, size + 1);
    boolean friend = friends(user, peer);
    if (!friend && rows.isEmpty() && db.history(user, peer, Long.MAX_VALUE, 1).isEmpty()) throw ApiException.missing();
    boolean more = rows.size() > size;
    var items = new ArrayList<>(rows.subList(0, Math.min(rows.size(), size)).stream().map(this::decoded).toList());
    Collections.reverse(items);
    Long read = db.readPosition(peer, user);
    return obj("items", items, "hasMore", more, "friend", friend, "peerReadId", read == null ? 0 : read);
  }
  /**
   * 校验好友关系及消息内容，以客户端消息标识保证发送幂等后持久化聊天记录。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：IDEMPOTENCY_CONFLICT：同一个发送编号不能用于不同消息；NOT_FRIENDS：请先添加好友，通过验证后才能聊天。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode send(String user, String peer, JsonNode body) { // 校验好友关系及消息内容，以客户端消息标识保证发送幂等后持久化聊天记录。
    return sendOutcome(user, peer, body).message();
  }
  /**
   * 校验好友关系及消息内容，以客户端消息标识保证发送幂等后持久化聊天记录。
   * <p>REST 与 WebSocket 共用这一条写入路径：同一个 clientId 重试返回原消息，正文或接收者不同则报冲突。
   * 事务内只发布 {@link MessagingSignals.MessageSent}，实时推送由提交后监听器执行；回滚不会产生成功事件。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：IDEMPOTENCY_CONFLICT：同一个发送编号不能用于不同消息；NOT_FRIENDS：请先添加好友，通过验证后才能聊天。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param body 请求正文或待写入的业务 JSON
   * @return 消息正文及其是否首次写入；幂等重试时 created 为 false
   */
  @Transactional
  public SendOutcome sendOutcome(String user, String peer, JsonNode body) { // 校验好友关系及消息内容，以客户端消息标识保证发送幂等后持久化聊天记录。
    String content = text(body, "content", 2000, true), client = text(body, "clientId", 36, true);
    invalid(client.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"), "clientId 必须为 UUID");
    lockPair(user, peer, true);
    var previous = db.byClient(user, client);
    if (previous != null) {
      if (!previous.recipientId().equals(peer) || !cipher.decrypt(previous.content()).equals(content))
        throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "同一个发送编号不能用于不同消息");
      return new SendOutcome(MAPPER.valueToTree(decoded(previous)), false);
    }
    if (!friends(user, peer)) throw new ApiException(403, "NOT_FRIENDS", "请先添加好友，通过验证后才能聊天");
    db.send(user, peer, client, cipher.encrypt(content), now());
    var saved = decoded(db.byClient(user, client));
    events.publishEvent(new MessagingSignals.MessageSent(saved));
    return new SendOutcome(MAPPER.valueToTree(saved), true);
  }
  /**
   * 检查客户端展示过的消息游标属于当前会话，再单调推进已读位置。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode readChat(String user, String peer, JsonNode body) { // 检查客户端展示过的消息游标属于当前会话，再单调推进已读位置。
    invalid(body.path("lastReadId").canConvertToLong() && body.path("lastReadId").isIntegralNumber(), "阅读位置无效");
    long id = body.path("lastReadId").asLong();
    lockPair(user, peer, false);
    if (db.ownsMessage(user, peer, id) != 1) throw ApiException.missing();
    Long previous = db.readPosition(user, peer);
    if (previous == null) db.insertRead(user, peer, id);
    else db.updateRead(user, peer, id);
    long effective = Math.max(id, previous == null ? 0 : previous);
    if (previous == null || effective > previous) events.publishEvent(new MessagingSignals.Read(user, peer, effective));
    return obj("lastReadId", effective);
  }
  /**
   * 返回当前用户加入的群聊会话摘要及未读数量。
   *
   * @param user 当前用户 ID
   * @return 群聊会话列表
   */
  public JsonNode groups(String user) { // 返回当前用户加入的群聊会话摘要及未读数量。
    return obj("items", db.groupConversations(user).stream().map(this::decoded).toList());
  }

  /**
   * 创建群聊并邀请当前用户的好友加入，创建者自动成为群主和成员。
   *
   * @param user 当前用户 ID
   * @param body 请求正文，包含群名称 name 与成员列表 memberIds
   * @return 新建群聊的基本信息与成员列表
   */
  @Transactional
  public JsonNode createGroup(String user, JsonNode body) { // 创建群聊并邀请当前用户的好友加入。
    String name = text(body, "name", 60, true);
    JsonNode members = body.path("memberIds");
    invalid(members.isArray(), "memberIds 必须是数组");
    var invited = new LinkedHashSet<String>();
    for (JsonNode item : members) {
      invalid(item.isTextual(), "成员 ID 必须是字符串");
      String member = item.asText().trim();
      requireUuid(member, "memberIds");
      invalid(!member.equals(user), "不能把自己重复加入群聊");
      invited.add(member);
    }
    invalid(!invited.isEmpty(), "请至少选择一位好友加入群聊");
    invalid(invited.size() <= 49, "群聊最多 50 人");
    var lockOrder = new TreeSet<>(invited);
    lockOrder.add(user);
    for (String id : lockOrder) if (db.lockUser(id) == null) throw ApiException.missing();
    for (String member : invited) {
      if (db.person(member) == null) throw ApiException.missing();
      if (!friends(user, member)) throw new ApiException(403, "NOT_FRIENDS", "只能邀请好友加入群聊");
    }
    String group = id(), now = now();
    db.createGroup(group, name, user, now);
    db.addGroupMember(group, user, now);
    for (String member : invited) db.addGroupMember(group, member, now);
    return groupData(group);
  }

  /**
   * 读取群聊详情；非成员按不存在处理，避免枚举群 ID。
   *
   * @param user 当前用户 ID
   * @param groupId 群聊 ID
   * @return 群聊基本信息及成员列表
   */
  public JsonNode groupDetail(String user, String groupId) { // 读取群聊详情与成员列表。
    requireGroupMember(groupId, user);
    return groupData(groupId);
  }

  /**
   * 分页读取群聊历史消息，仅群成员可访问。
   *
   * @param user 当前用户 ID
   * @param groupId 群聊 ID
   * @param before 分页消息游标
   * @param limit 每页条数
   * @return 按时间正序排列的消息页及群信息
   */
  public JsonNode groupHistory(String user, String groupId, long before, int limit) { // 分页读取群聊历史消息。
    int size = pageSize(limit);
    invalid(before > 0, "历史消息游标无效");
    requireGroupMember(groupId, user);
    var rows = db.groupHistory(groupId, before, size + 1);
    boolean more = rows.size() > size;
    var items = new ArrayList<>(rows.subList(0, Math.min(rows.size(), size)).stream().map(this::decoded).toList());
    Collections.reverse(items);
    return obj("items", items, "hasMore", more, "group", groupData(groupId));
  }

  /**
   * 通过 REST 向群聊发送消息，复用 WebSocket 的幂等和持久化链路。
   *
   * @param user 当前用户 ID
   * @param groupId 群聊 ID
   * @param body 请求正文，包含 clientId 与 content
   * @return 已提交的群聊消息
   */
  @Transactional
  public JsonNode sendGroup(String user, String groupId, JsonNode body) { // 向群聊发送一条消息。
    return sendGroupOutcome(user, groupId, body).message();
  }

  /**
   * 校验群成员身份与消息内容，以 clientId 保证发送幂等并持久化群聊消息。
   * <p>事务内发布 {@link MessagingSignals.GroupMessageSent}，提交后由实时网关推送本实例连接，
   * 并通过 RabbitMQ 广播给其它实例上的群成员连接；离线成员通过数据库历史补拉。</p>
   *
   * @param user 发送者用户 ID
   * @param groupId 群聊 ID
   * @param body 请求正文，包含 clientId 与 content
   * @return 消息正文及是否首次写入
   */
  @Transactional
  public SendOutcome sendGroupOutcome(String user, String groupId, JsonNode body) { // 持久化群聊消息并发布提交后实时信号。
    String content = text(body, "content", 2000, true), client = text(body, "clientId", 36, true);
    requireUuid(client, "clientId");
    requireGroupMember(groupId, user);
    if (db.lockUser(user) == null) throw ApiException.missing();
    var previous = db.groupMessageByClient(user, client);
    if (previous != null) {
      if (!previous.groupId().equals(groupId) || !cipher.decrypt(previous.content()).equals(content))
        throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "同一个发送编号不能用于不同消息");
      return new SendOutcome(MAPPER.valueToTree(decoded(previous)), false);
    }
    GroupInfo info = db.groupInfo(groupId);
    if (info == null) throw ApiException.missing();
    db.sendGroup(groupId, user, client, cipher.encrypt(content), now());
    var saved = decoded(db.groupMessageByClient(user, client));
    events.publishEvent(new MessagingSignals.GroupMessageSent(groupId, info.name(), saved));
    return new SendOutcome(MAPPER.valueToTree(saved), true);
  }

  /**
   * 推进当前用户在群聊内的已读位置，游标必须属于该群的历史消息。
   *
   * @param user 当前用户 ID
   * @param groupId 群聊 ID
   * @param body 请求正文，包含 lastReadId
   * @return 生效后的已读游标与剩余未读数
   */
  @Transactional
  public JsonNode readGroup(String user, String groupId, JsonNode body) { // 更新群聊已读游标。
    invalid(body.path("lastReadId").isIntegralNumber(), "阅读位置无效");
    long id = body.path("lastReadId").asLong();
    requireGroupMember(groupId, user);
    if (db.ownsGroupMessage(groupId, id) != 1) throw ApiException.missing();
    Long previous = db.groupReadPosition(groupId, user);
    long effective = Math.max(id, previous == null ? 0 : previous);
    if (previous == null || effective > previous) db.updateGroupRead(groupId, user, effective);
    return obj("lastReadId", effective, "unread", db.unreadInGroup(groupId, user));
  }

  /** 群聊详情：校验群存在并汇总成员列表。 */
  private JsonNode groupData(String groupId) { // 组装群聊详情。
    GroupInfo info = db.groupInfo(groupId);
    if (info == null) throw ApiException.missing();
    return obj("id", info.id(), "name", info.name(), "ownerId", info.ownerId(),
        "memberCount", info.memberCount(), "members", db.groupMembers(groupId));
  }

  /** 非群成员统一按不存在处理，防止猜测群 ID 获取内容。 */
  private void requireGroupMember(String groupId, String user) { // 校验群成员身份。
    if (db.groupMember(groupId, user) == 0) throw ApiException.missing();
  }

  /** 校验 UUID 格式，群成员和消息幂等键共用。 */
  private void requireUuid(String value, String field) { // 校验 UUID 字符串。
    invalid(value != null && value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"),
        field + " 必须为 UUID");
  }

  /**
   * 按当前用户及游标读取教学通知，并受分页上限约束。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode notices(String user, long before, int limit) { // 按当前用户及游标读取教学通知，并受分页上限约束。
    int size = pageSize(limit); invalid(before > 0, "通知游标无效");
    var rows = db.notices(user, before, size + 1);
    return obj("items", rows.subList(0, Math.min(rows.size(), size)).stream().map(this::decoded).toList(),
        "hasMore", rows.size() > size);
  }
  /**
   * 校验并限制消息分页大小，避免单次返回过多记录。
   *
   * @param limit 允许返回的最大条数
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private int pageSize(int limit) { // 校验并限制消息分页大小，避免单次返回过多记录。
     invalid(limit >= 1 && limit <= 100, "每页数量必须为 1～100"); return limit; }
  /**
   * 仅更新当前用户拥有的单条通知已读状态。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode readNotice(String user, long id) { // 仅更新当前用户拥有的单条通知已读状态。
    if (db.ownsNotice(user, id) == 0) throw ApiException.missing();
    db.readNotice(user, id);
    events.publishEvent(new MessagingSignals.Notice(user, id, "read"));
    return obj("id", id);
  }
  /**
   * 将当前用户尚未读取的教学通知统一标记为已读。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  public JsonNode readAllNotices(String user) { // 将当前用户尚未读取的教学通知统一标记为已读。
    db.readAllNotices(user);
    events.publishEvent(new MessagingSignals.Notice(user, 0L, "readAll"));
    return obj("read", true);
  }
  /**
   * 在教学写入事务中创建任务相关通知，使用事件标识防止重复通知。
   * <p>写入后立即在<b>原事务内</b>发布通知事件：{@link com.kaoyan.ai.infrastructure.realtime.ChatRealtimeGateway}
   * 以 AFTER_COMMIT 消费，提交成功才推送给所属用户，事务回滚则不推送。RabbitMQ 关闭时，
   * 单实例内的新增教学通知仍通过该事件实时到达。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param owner 资源所属用户或 public 公开归属
   * @param actor 执行管理动作的用户 ID
   * @param task 当前学习或教学任务
   * @param kind 后台任务或资源的业务种类
   * @param title 任务、通知或页面标题
   * @param content 聊天、作业或通知的正文内容
   */
  @Transactional
  public void notifyTask(String owner, String actor, String task, String kind, String title, String content) { // 在教学写入事务中创建任务相关通知，使用事件标识防止重复通知。
    String plainContent = content.length() > 2000 ? content.substring(0, 2000) : content;
    db.notifyTask(owner, actor, task, kind, cipher.encrypt(title), cipher.encrypt(plainContent), now());
    // 通知 ID 由数据库生成但 Mapper 不返回；前端收到事件只需刷新未读，因此这里用 0 表示“有新通知”。
    events.publishEvent(new MessagingSignals.Notice(owner, 0L, kind));
  }

  /**
   * 将持久化聊天记录中的密文正文还原为明文，供接口返回和实时推送复用。
   *
   * @param chat 数据库读取的聊天记录
   * @return 正文已解密的记录，null 原样返回
   */
  private Chat decoded(Chat chat) {
    return chat == null ? null : new Chat(chat.id(), chat.senderId(), chat.recipientId(), chat.clientId(),
        cipher.decrypt(chat.content()), chat.createdAt());
  }

  /** 解密群聊消息正文。 */
  private GroupChat decoded(GroupChat chat) { // 还原文群聊消息正文。
    return chat == null ? null : new GroupChat(chat.id(), chat.groupId(), chat.senderId(), chat.senderName(),
        chat.clientId(), cipher.decrypt(chat.content()), chat.createdAt());
  }

  /** 解密群聊会话摘要中的最近一条消息。 */
  private GroupConversation decoded(GroupConversation conversation) { // 还原群聊会话摘要正文。
    return conversation == null ? null : new GroupConversation(conversation.id(), conversation.name(),
        conversation.ownerId(), conversation.memberCount(), cipher.decrypt(conversation.content()),
        conversation.createdAt(), conversation.lastId(), conversation.unread());
  }

  /**
   * 将好友申请中的加密留言还原为明文。
   *
   * @param request 数据库读取的好友申请
   * @return 留言已解密的申请，null 原样返回
   */
  private FriendRequest decoded(FriendRequest request) {
    return request == null ? null : new FriendRequest(request.id(), request.senderId(), request.recipientId(),
        request.displayName(), cipher.decrypt(request.greeting()), request.status(), request.updatedAt());
  }

  /**
   * 将会话摘要中的最近消息密文还原为明文。
   *
   * @param conversation 数据库读取的会话摘要
   * @return 最近消息已解密的摘要，null 原样返回
   */
  private Conversation decoded(Conversation conversation) {
    return conversation == null ? null : new Conversation(conversation.id(), conversation.displayName(),
        cipher.decrypt(conversation.content()), conversation.createdAt(), conversation.lastId(),
        conversation.unread());
  }

  /**
   * 将教学通知的加密标题与正文还原为明文。
   *
   * @param notice 数据库读取的教学通知
   * @return 标题与正文已解密的通知，null 原样返回
   */
  private Notice decoded(Notice notice) {
    return notice == null ? null : new Notice(notice.id(), notice.actorId(), notice.actorName(), notice.taskId(),
        notice.kind(), cipher.decrypt(notice.title()), cipher.decrypt(notice.content()), notice.createdAt(),
        notice.read());
  }
}
