/**
 * 文件说明：站内消息持久化值对象集合，描述联系人、聊天记录和会话摘要等查询结果。
 */
package com.kaoyan.ai.model.messaging.dto.projection;

/**
 * 站内消息持久化值对象集合，描述联系人、聊天记录和会话摘要等查询结果。
 */
public final class MessagingModels {
  /**
   * 创建MessagingModels实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private MessagingModels() { // 限制工具类实例化。
  }
  /**
   * 消息联系人查询结果，仅携带联系展示所需的身份字段。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param displayName 对外展示名称
   */
  public record Person(String id, String displayName) {}
  /**
   * 好友申请数据，承载申请双方、留言、状态及更新时间。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param senderId 调用方传入的 {@code senderId}（类型 {@code String}），参与本方法说明的处理流程
   * @param recipientId 调用方传入的 {@code recipientId}（类型 {@code String}），参与本方法说明的处理流程
   * @param displayName 对外展示名称
   * @param greeting 好友申请验证留言
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param updatedAt 记录更新时间
   */
  public record FriendRequest(String id, String senderId, String recipientId, String displayName,
      String greeting, String status, String updatedAt) {}
  /**
   * 持久化聊天消息，承载双方身份、客户端幂等键、内容和时间。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param senderId 调用方传入的 {@code senderId}（类型 {@code String}），参与本方法说明的处理流程
   * @param recipientId 调用方传入的 {@code recipientId}（类型 {@code String}），参与本方法说明的处理流程
   * @param clientId 客户端生成的消息幂等标识
   * @param content 聊天、作业或通知的正文内容
   * @param createdAt 记录创建时间
   */
  public record Chat(long id, String senderId, String recipientId, String clientId, String content, String createdAt) {}
  /**
   * 会话摘要结果，承载对方信息、最近消息、游标及未读计数。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param displayName 对外展示名称
   * @param content 聊天、作业或通知的正文内容
   * @param createdAt 记录创建时间
   * @param lastId 当前会话最近消息序号
   * @param unread 未读消息数量
   */
  public record Conversation(String id, String displayName, String content, String createdAt, long lastId, int unread) {}
  /**
   * 群聊基本信息，包含群主与成员数量。
   *
   * @param id 群 ID
   * @param name 群名称
   * @param ownerId 群主用户 ID
   * @param memberCount 当前成员数量
   */
  public record GroupInfo(String id, String name, String ownerId, int memberCount) {}
  /**
   * 群聊会话摘要，供消息列表展示最近一条消息与未读数。
   *
   * @param id 群 ID
   * @param name 群名称
   * @param ownerId 群主用户 ID
   * @param memberCount 当前成员数量
   * @param content 最近一条消息正文（尚未发言时为空）
   * @param createdAt 最近一条消息或建群时间
   * @param lastId 最近一条群消息 ID，没有消息时为 0
   * @param unread 当前用户未读消息数
   */
  public record GroupConversation(String id, String name, String ownerId, int memberCount, String content,
      String createdAt, long lastId, int unread) {}
  /**
   * 群聊消息，额外携带发送者展示名，便于同一群聊内区分成员。
   *
   * @param id 消息 ID
   * @param groupId 群 ID
   * @param senderId 发送者用户 ID
   * @param senderName 发送者展示名
   * @param clientId 客户端幂等标识
   * @param content 消息正文
   * @param createdAt 发送时间
   */
  public record GroupChat(long id, String groupId, String senderId, String senderName, String clientId,
      String content, String createdAt) {}
  /**
   * 教学通知结果，承载接收者可见的通知内容及已读状态。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param actorId 调用方传入的 {@code actorId}（类型 {@code String}），参与本方法说明的处理流程
   * @param actorName 调用方传入的 {@code actorName}（类型 {@code String}），参与本方法说明的处理流程
   * @param taskId 计划或教学任务 ID
   * @param kind 后台任务或资源的业务种类
   * @param title 任务、通知或页面标题
   * @param content 聊天、作业或通知的正文内容
   * @param createdAt 记录创建时间
   * @param read 调用方传入的 {@code read}（类型 {@code boolean}），参与本方法说明的处理流程
   */
  public record Notice(long id, String actorId, String actorName, String taskId, String kind,
      String title, String content, String createdAt, boolean read) {}
}
