/**
 * 文件说明：教学任务附件元信息，保存老师随任务下发的附件标识、名称、类型与大小。
 */
package com.kaoyan.ai.model.teaching.dto.projection;

/**
 * 教学任务附件元信息，供任务视图展示附件列表使用。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段。</p>
 *
 * @param id 附件 ID
 * @param fileName 附件下载时展示的文件名
 * @param contentType 附件内容类型
 * @param sizeBytes 文件大小，单位字节
 */
public record TaskAttachment(String id, String fileName, String contentType, int sizeBytes) {}
