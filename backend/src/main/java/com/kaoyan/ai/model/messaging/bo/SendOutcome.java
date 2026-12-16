/**
 * 文件说明：一次发送的业务结果。
 */
package com.kaoyan.ai.model.messaging.bo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 一次发送的业务结果。
 *
 * @param message 已提交（或幂等命中）的完整消息正文，字段与聊天历史中的消息一致
 * @param created 是否本次新写入；同 clientId 幂等重试为 false，推送时需要据此避免重复写库语义
 */
public record SendOutcome(JsonNode message, boolean created) {}
