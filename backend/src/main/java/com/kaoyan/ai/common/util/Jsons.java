/**
 * 文件说明：JSON 与通用值工具，集中构造和解析 JSON、生成标识及格式化时间，供接口 DTO 和业务服务使用。
 */
package com.kaoyan.ai.common.util;

import com.kaoyan.ai.common.exception.ApiException;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.*;
import java.util.*;

/**
 * 契约 DTO 的 JSON 构造器；业务实体中的私密字段不进入 DTO。
 * JSON 与通用值工具，集中构造和解析 JSON、生成标识及格式化时间，供接口 DTO 和业务服务使用。
 */
public final class Jsons {
  public static final ObjectMapper MAPPER = new ObjectMapper();
  public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  /**
   * 创建Jsons实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private Jsons() { // 限制工具类实例化。
  }

  /**
   * 按交替键值参数构造 JSON 对象，供接口及业务响应组装使用。
   *
   * @param pairs 交替排列的 JSON 字段名和值
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static ObjectNode obj(Object... pairs) { // 按交替键值参数构造 JSON 对象，供接口及业务响应组装使用。
    ObjectNode n = MAPPER.createObjectNode();
    for (int i = 0; i < pairs.length; i += 2)
      n.set(pairs[i].toString(), MAPPER.valueToTree(pairs[i + 1]));
    return n;
  }

  /**
   * 将可变参数转换为 JSON 数组，统一数组构造方式。
   *
   * @param values 待处理的可变参数或集合
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static ArrayNode arr(Object... values) { // 将可变参数转换为 JSON 数组，统一数组构造方式。
    return MAPPER.valueToTree(Arrays.asList(values));
  }

  /**
   * 将 JSON 文本解析为节点，解析错误交由调用链处理。
   *
   * @param s 待解析或摘要计算的字符串
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static JsonNode parse(String s) { // 将 JSON 文本解析为节点，解析错误交由调用链处理。
    try {
      return MAPPER.readTree(s);
    } catch (Exception e) {
      throw new IllegalStateException("持久化 JSON 无法解析", e);
    }
  }

  /**
   * 生成 UUID 字符串，作为对外资源标识使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String id() { // 生成 UUID 字符串，作为对外资源标识使用。
    return UUID.randomUUID().toString();
  }

  /**
   * 返回当前时刻的标准时间字符串，供创建和更新时间字段使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String now() { // 返回当前时刻的标准时间字符串，供创建和更新时间字段使用。
    return Instant.now().toString();
  }

  /**
   * 按项目业务时区取得当前日期，供计划和统计日期计算使用。
   *
   * @return 处理得到的 {@code LocalDate} 对象，供调用链后续步骤使用
   */
  public static LocalDate today() { // 按项目业务时区取得当前日期，供计划和统计日期计算使用。
    return LocalDate.now(ZONE);
  }

  /**
   * 读取 JSON 文本字段并按约定检查其是否可用。
   *
   * @param n 待规范化的 JSON 节点
   * @param k JSON 字段名或业务键
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String text(JsonNode n, String k) { // 读取 JSON 文本字段并按约定检查其是否可用。
    return n.path(k).asText();
  }

  /**
   * 检查业务前置条件，条件不满足时抛出带说明的输入错误。
   *
   * @param condition 必须满足的业务前置条件
   * @param message 对外或日志使用的错误说明
   */
  public static void require(boolean condition, String message) { // 检查业务前置条件，条件不满足时抛出带说明的输入错误。
    if (!condition) throw new ApiException(422, "VALIDATION_FAILED", message);
  }

  /**
   * 读取资源版本并与请求版本核对，避免旧版本请求覆盖并发修改。
   * <p>业务拒绝：VERSION_CONFLICT：数据已变化，请刷新后重试。</p>
   *
   * @param n 待规范化的 JSON 节点
   * @param expected 用于判定的标准答案
   */
  public static void version(JsonNode n, int expected) { // 读取资源版本并与请求版本核对，避免旧版本请求覆盖并发修改。
    if (n.path("version").asInt() != expected)
      throw new ApiException(409, "VERSION_CONFLICT", "数据已变化，请刷新后重试");
  }

  /**
   * 按请求分页条件截取结果并组装分页信息，供列表接口复用。
   *
   * @param list 待处理的结果列表
   * @param q 用户检索关键字
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static ObjectNode page(List<? extends JsonNode> list, JsonNode q) { // 按请求分页条件截取结果并组装分页信息，供列表接口复用。
    int p = q.path("page").asInt(1), s = q.path("pageSize").asInt(20);
    int start = Math.min(list.size(), (p - 1) * s);
    return obj(
        "items",
        list.subList(start, Math.min(list.size(), start + s)),
        "page",
        p,
        "pageSize",
        s,
        "total",
        list.size());
  }
}
