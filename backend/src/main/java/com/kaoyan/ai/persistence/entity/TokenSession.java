/**
 * 文件说明：令牌会话行映射，记录访问令牌标识、刷新令牌摘要、会话族、当前角色、认证版本及有效期。
 */
package com.kaoyan.ai.persistence.entity;

import java.sql.Timestamp;

/**
 * 刷新凭证只保存 SHA-256 摘要，不保存浏览器持有的随机原文。
 * 令牌会话行映射，记录访问令牌标识、刷新令牌摘要、会话族、当前角色、认证版本及有效期。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param tokenId 调用方传入的 {@code tokenId}（类型 {@code String}），参与本方法说明的处理流程
 * @param userId 用户 ID
 * @param familyId 调用方传入的 {@code familyId}（类型 {@code String}），参与本方法说明的处理流程
 * @param refreshHash 调用方传入的 {@code refreshHash}（类型 {@code String}），参与本方法说明的处理流程
 * @param refreshExpiresAt 调用方传入的 {@code refreshExpiresAt}（类型 {@code Timestamp}），参与本方法说明的处理流程
 * @param lastSeenAt 调用方传入的 {@code lastSeenAt}（类型 {@code Timestamp}），参与本方法说明的处理流程
 * @param activeRole 当前工作空间角色编码
 * @param authVersion 账号认证版本，变更后旧会话失效
 */
public record TokenSession(String tokenId, String userId, String familyId, String refreshHash,
    Timestamp refreshExpiresAt, Timestamp lastSeenAt, String activeRole, long authVersion) {}
