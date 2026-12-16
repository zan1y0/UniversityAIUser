/**
 * 文件说明：教学班级行映射，承载班级标识、教师、班级码及班级展示信息。
 */
package com.kaoyan.ai.model.teaching.data;

/**
 * 教学班级行映射，承载班级标识、教师、班级码及班级展示信息。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param id 当前操作定位的资源标识，具体资源类型见方法说明
 * @param teacherId 调用方传入的 {@code teacherId}（类型 {@code String}），参与本方法说明的处理流程
 * @param code 业务错误码或待验证编码
 * @param name 当前操作使用的字段名、模型名或展示名称
 * @param teacherName 调用方传入的 {@code teacherName}（类型 {@code String}），参与本方法说明的处理流程
 * @param memberCount 调用方传入的 {@code memberCount}（类型 {@code long}），参与本方法说明的处理流程
 */
public record TeachingClass(String id, String teacherId, String code, String name,
    String teacherName, long memberCount) {}
