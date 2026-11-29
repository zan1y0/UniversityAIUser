/**
 * 文件说明：跨实例事件广播消息，携带用户与事件标识，通知其他实例从数据库 outbox 读取并推送事件。
 */
package com.kaoyan.ai.infrastructure.mq;

/**
 * 事件广播消息：某个用户的 outbox 里新增了一条事件，各实例收到后立刻推给自己本地的 SSE 连接。
 *
 * <p>事件正文仍从 event_outbox 读取（带 Last-Event-ID 游标），消息丢了也不影响：1 秒轮询会补推。
 *
 * @param userId 事件所属用户
 * @param eventId event_outbox 主键
 *
 * 跨实例事件广播消息，携带用户与事件标识，通知其他实例从数据库 outbox 读取并推送事件。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param userId 用户 ID
 * @param eventId 数据库事件序号
 */
public record EventBroadcast(String userId, String eventId) {}