/**
 * 文件说明：院校专业目录查询结果映射，同时承载用于接口展示的聚合数据和原始目录证据。
 */
package com.kaoyan.ai.model.catalog.dto.projection;

/**
 * 院校专业目录查询结果映射，同时承载用于接口展示的聚合数据和原始目录证据。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param payload 待保存或推送的 JSON 负载
 * @param original 原始导入证据或修改前数据
 */
public record ProgramCatalogRow(String payload, String original) {}
