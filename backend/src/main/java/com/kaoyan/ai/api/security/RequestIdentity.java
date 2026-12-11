/**
 * 文件说明：当前请求身份值对象，保存认证后的用户 ID 与当前工作空间角色，供安全上下文使用。
 */
package com.kaoyan.ai.api.security;
/**
 * 当前请求身份值对象，保存认证后的用户 ID 与当前工作空间角色，供安全上下文使用。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param userId 用户 ID
 * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
 */
public record RequestIdentity(String userId,String role) {}
