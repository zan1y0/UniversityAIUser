/**
 * 文件说明：业务请求上下文值对象，汇集当前用户、路径参数、查询参数和请求正文，供领域服务统一读取。
 */
package com.kaoyan.ai.service.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * 业务请求上下文值对象，汇集当前用户、路径参数、查询参数和请求正文，供领域服务统一读取。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param user 当前用户或记录所属用户的 ID
 * @param paths 接口路径参数集合
 * @param query 查询条件或查询参数 JSON
 * @param body 请求正文或待写入的业务 JSON
 */
public record DomainContext(String user, Map<String, String> paths, JsonNode query, JsonNode body) {
  /**
   * 按名称读取路径参数，供资源 ID 等业务定位使用。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 对应名称的路径参数值
   */
  public String path(String name) { // 按名称读取路径参数，供资源 ID 等业务定位使用。
    return paths.get(name);
  }

  /**
   * 按名称读取查询参数文本，供筛选和分页条件使用。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 对应查询参数的文本值
   */
  public String q(String name) { // 按名称读取查询参数文本，供筛选和分页条件使用。
    return query.path(name).asText();
  }

  /**
   * 按名称读取请求正文中的文本字段，供业务输入处理使用。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 对应请求正文字段的文本值
   */
  public String b(String name) { // 按名称读取请求正文中的文本字段，供业务输入处理使用。
    return body.path(name).asText();
  }

  /**
   * 按名称读取整数查询参数，缺少时使用调用方提供的默认值。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 解析后的整数查询参数，未提供时返回调用方指定的默认值
   */
  public int integer(String name) { // 按名称读取整数查询参数，缺少时使用调用方提供的默认值。
    return body.path(name).asInt();
  }
}
