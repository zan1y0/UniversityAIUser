/**
 * 文件说明：账号输入校验工具，统一限制请求字段并校验邮箱、口令、显示名及字符串等输入。
 */
package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.require;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 账号输入校验工具，统一限制请求字段并校验邮箱、口令、显示名及字符串等输入。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
public final class AccountInputs {
  private static final Pattern EMAIL = Pattern.compile(
      "[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

  /**
   * 创建AccountInputs实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private AccountInputs() { // 限制工具类实例化。
  }

  /**
   * 限制请求正文允许出现的字段，拒绝未知字段以避免客户端额外注入账号属性。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param allowed 允许出现的字段或值集合
   */
  public static void fields(JsonNode body, String... allowed) { // 限制请求正文允许出现的字段，拒绝未知字段以避免客户端额外注入账号属性。
    require(body != null && body.isObject(), "请输入请求数据");
    var names = Set.of(allowed);
    body.fieldNames().forEachRemaining(key -> require(names.contains(key), "未知请求参数"));
  }

  /**
   * 读取必需的文本字段，拒绝缺失或类型不符的数据。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String string(JsonNode body, String key) { // 读取必需的文本字段，拒绝缺失或类型不符的数据。
    require(body.path(key).isTextual(), "请填写完整的账号信息");
    return body.path(key).asText();
  }

  /**
   * 去除邮箱首尾空格、统一大小写并检查长度和基本格式。
   *
   * @param input 预测或择校规则的完整输入
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String email(String input) { // 去除邮箱首尾空格、统一大小写并检查长度和基本格式。
    String value = input.strip().toLowerCase(Locale.ROOT);
    int at = value.indexOf('@');
    require(value.length() <= 254 && EMAIL.matcher(value).matches() && !value.startsWith(".")
        && !value.contains("..") && at > 0 && value.charAt(at - 1) != '.', "请输入有效的邮箱");
    return value;
  }

  /**
   * 读取并校验新密码和确认密码，要求两者一致且满足密码规则。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String password(JsonNode body) { // 读取并校验新密码和确认密码，要求两者一致且满足密码规则。
    String password = credential(body, "password");
    require(password.length() >= 8 && password.matches("(?s).*[A-Za-z].*")
        && password.matches("(?s).*\\d.*"), "密码必须至少8个字符并包含字母和数字");
    require(password.equals(string(body, "confirmPassword")), "两次输入的密码不一致");
    return password;
  }

  /**
   * 读取用于身份验证的密码字段，检查可接受的长度和数据类型。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String credential(JsonNode body, String key) { // 读取用于身份验证的密码字段，检查可接受的长度和数据类型。
    String password = string(body, key);
    require(!password.isEmpty() && password.getBytes(StandardCharsets.UTF_8).length <= 72,
        "密码长度无效");
    return password;
  }

  /**
   * 规范化并校验用户或角色显示名称的内容及长度。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String name(String value) { // 规范化并校验用户或角色显示名称的内容及长度。
    String stripped = value.strip();
    require(!stripped.isBlank() && stripped.length() <= 32
        && stripped.chars().noneMatch(Character::isISOControl), "姓名或昵称需为1～32个字符");
    return stripped;
  }
}
