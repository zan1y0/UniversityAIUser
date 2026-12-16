/**
 * 文件说明：批量读取原始记录时的“用户 + JSON”投影，供每日统计按用户分组使用。
 */
package com.kaoyan.ai.model.record.dto.projection;

/**
 * 通用表 attempts / study_events 的批量查询结果。
 *
 * @param ownerId 记录所属用户（owner_id）
 * @param payload 行内 JSON（payload）
 */
public record OwnerPayload(String ownerId, String payload) {}
