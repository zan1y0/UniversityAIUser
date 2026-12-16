/**
 * 文件说明：幂等请求结果行映射，保存请求指纹、响应状态、响应正文与创建时间，用于重复请求复用结果。
 */
package com.kaoyan.ai.model.idempotency.data;

import java.time.Instant;

/**
 * 幂等请求结果行映射，保存请求指纹、响应状态、响应正文与创建时间，用于重复请求复用结果。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param fingerprint 规范化请求或输入内容的摘要
 * @param statusCode 调用方传入的 {@code statusCode}（类型 {@code int}），参与本方法说明的处理流程
 * @param responseBody 调用方传入的 {@code responseBody}（类型 {@code String}），参与本方法说明的处理流程
 * @param createdAt 记录创建时间
 */
public record IdempotencyEntry(String fingerprint, int statusCode, String responseBody, Instant createdAt) {}
