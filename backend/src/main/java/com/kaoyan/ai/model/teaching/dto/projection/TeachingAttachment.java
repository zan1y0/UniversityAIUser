/**
 * 文件说明：教学附件元信息映射，保存附件名称与字节大小，供附件展示和下载响应使用。
 */
package com.kaoyan.ai.model.teaching.dto.projection;

/**
 * 教学附件元信息映射，保存附件名称与字节大小，供附件展示和下载响应使用。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param fileName 附件下载时展示的文件名
 * @param sizeBytes 文件大小，单位字节
 */
public record TeachingAttachment(String fileName, int sizeBytes) {}
