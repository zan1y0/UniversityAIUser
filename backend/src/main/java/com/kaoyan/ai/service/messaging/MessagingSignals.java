/**
 * 文件说明：站内消息领域信号：在业务事务内发布，只在提交成功后投递到实时通道。
 */
package com.kaoyan.ai.service.messaging;

import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.Chat;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.GroupChat;

/**
 * 站内消息领域信号：在业务事务内发布，只在提交成功后投递到实时通道。
 * <p>
 * 这些信号带有明确的接收人，用于取代「只广播“数据变了”再让客户端全量查询」的旧模式；
 * 回滚时不会发布，因此不会出现“推送了但数据库没有”的成功事件。
 */
public final class MessagingSignals {
  private MessagingSignals() { // 限制工具类实例化。
  }

  /** 一条聊天消息已提交，需要推送给接收方与发送方的其它连接。 */
  public record MessageSent(Chat message) {}

  /** 一条群聊消息已提交，需要推送给本实例及集群内其它实例上的群成员连接。 */
  public record GroupMessageSent(String groupId, String groupName, GroupChat message) {}

  /** 已读位置已推进，需要通知对端。 */
  public record Read(String readerId, String peerId, long lastReadId) {}

  /** 好友关系发生变化，需要通知双方刷新好友列表与聊天入口。 */
  public record Friend(String userId, String peerId, String action) {}

  /** 使用者的教学通知出现变化（新增或已读）。 */
  public record Notice(String ownerId, long id, String kind) {}
}
