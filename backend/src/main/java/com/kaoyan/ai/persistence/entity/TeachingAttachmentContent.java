/**
 * 文件说明：教学附件二进制内容映射，将数据库读取的文件字节传递给下载服务。
 */
package com.kaoyan.ai.persistence.entity;

/**
 * 教学附件二进制内容映射，将数据库读取的文件字节传递给下载服务。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param bytes 实际文件二进制内容
 */
public record TeachingAttachmentContent(byte[] bytes) {}
