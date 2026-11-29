/**
 * 文件说明：任务入队通知值对象，仅携带用户和任务标识，实际任务内容及状态以数据库记录为准。
 */
package com.kaoyan.ai.infrastructure.mq;

/**
 * 任务投递消息：任务行已经写进 jobs 表，这里只告诉消费方“有一个新任务可以跑了”。
 *
 * <p>消息里只带标识，不带业务数据：消费方仍以数据库为准，重复投递也只是多一次抢占失败，
 * 因此可以安全地重试、重放。
 *
 * @param userId 任务所属用户
 * @param jobId jobs 表主键
 *
 * 任务入队通知值对象，仅携带用户和任务标识，实际任务内容及状态以数据库记录为准。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param userId 用户 ID
 * @param jobId 调用方传入的 {@code jobId}（类型 {@code String}），参与本方法说明的处理流程
 */
public record JobQueued(String userId, String jobId) {}