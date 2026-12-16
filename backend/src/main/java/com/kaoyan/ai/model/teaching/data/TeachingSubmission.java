/**
 * 文件说明：学生作业提交行映射，承载任务、学生提交内容及批改相关状态。
 */
package com.kaoyan.ai.model.teaching.data;

/**
 * 学生作业提交行映射，承载任务、学生提交内容及批改相关状态。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param taskId 计划或教学任务 ID
 * @param content 聊天、作业或通知的正文内容
 * @param submittedAt 作业提交时间
 * @param score 学生作业或考试成绩
 * @param feedback 调用方传入的 {@code feedback}（类型 {@code String}），参与本方法说明的处理流程
 * @param gradedAt 调用方传入的 {@code gradedAt}（类型 {@code String}），参与本方法说明的处理流程
 */
public record TeachingSubmission(String taskId, String content, String submittedAt,
    Integer score, String feedback, String gradedAt) {}
