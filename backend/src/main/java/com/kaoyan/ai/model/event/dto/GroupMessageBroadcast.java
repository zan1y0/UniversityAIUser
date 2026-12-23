/**
 * 文件说明：跨实例群聊消息广播载体，携带来源实例、群信息和完整消息正文。
 */
package com.kaoyan.ai.model.event.dto;

import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.GroupChat;

/**
 * 群聊消息广播。
 * <p>发送实例把已提交的群聊消息发布到 RabbitMQ topic 交换机，每个实例通过自己的匿名独占队列收到完整帧，
 * 再只推送给连接在本实例上的群成员；来源实例忽略自己的回环消息，避免重复推送。未在线成员不做离线队列，
 * 上线后按数据库历史补拉。</p>
 *
 * @param origin 发布该消息的实例 ID
 * @param groupId 群聊 ID
 * @param groupName 群名称，供接收端没有群摘要时直接展示
 * @param message 已提交并解密的群聊消息
 */
public record GroupMessageBroadcast(String origin, String groupId, String groupName, GroupChat message) {}