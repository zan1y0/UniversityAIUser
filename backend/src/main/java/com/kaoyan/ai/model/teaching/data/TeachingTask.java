/**
 * 文件说明：教学任务行映射，承载教师、学生、任务内容、截止时间、状态及版本等信息。
 */
package com.kaoyan.ai.model.teaching.data;

/**
 * 教学任务行映射，承载教师、学生、任务内容、截止时间、状态及版本等信息。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param id 当前操作定位的资源标识，具体资源类型见方法说明
 * @param teacherId 调用方传入的 {@code teacherId}（类型 {@code String}），参与本方法说明的处理流程
 * @param studentId 调用方传入的 {@code studentId}（类型 {@code String}），参与本方法说明的处理流程
 * @param title 任务、通知或页面标题
 * @param description 调用方传入的 {@code description}（类型 {@code String}），参与本方法说明的处理流程
 * @param deadline 任务或考试截止时间
 * @param status HTTP 状态码或业务状态值，具体类型见签名
 * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
 * @param createdAt 记录创建时间
 * @param completedAt 业务完成时间
 * @param classId 教学班级 ID
 * @param requiresSubmission 调用方传入的 {@code requiresSubmission}（类型 {@code boolean}），参与本方法说明的处理流程
 * @param publicationId 调用方传入的 {@code publicationId}（类型 {@code String}），参与本方法说明的处理流程
 */
public record TeachingTask(String id, String teacherId, String studentId, String title,
    String description, String deadline, String status, int version, String createdAt, String completedAt,
    String classId, boolean requiresSubmission, String publicationId) {}
