/**
 * 文件说明：教学任务附件内容，提供下载响应所需的文件名、内容类型与字节内容。
 */
package com.kaoyan.ai.persistence.entity;

/**
 * 教学任务附件内容，用于构造下载响应。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段。</p>
 *
 * @param fileName 附件下载时展示的文件名
 * @param contentType 附件内容类型
 * @param bytes 附件字节内容
 */
public record TaskAttachmentFile(String fileName, String contentType, byte[] bytes) {}
