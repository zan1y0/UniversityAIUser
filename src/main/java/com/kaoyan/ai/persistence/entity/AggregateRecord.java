/**
 * 文件说明：通用聚合表行映射，保存资源标识、所属用户、乐观锁版本和 JSON 负载。
 */
package com.kaoyan.ai.persistence.entity;

/**
 * 与既有聚合表对应，不改写历史 JSON 数据。
 * 通用聚合表行映射，保存资源标识、所属用户、乐观锁版本和 JSON 负载。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param id 当前操作定位的资源标识，具体资源类型见方法说明
 * @param ownerId 记录所属用户 ID
 * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
 * @param payload 待保存或推送的 JSON 负载
 */
public record AggregateRecord(String id, String ownerId, Integer version, String payload) {}
