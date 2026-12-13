/**
 * 文件说明：兼容账号实体，保存登录名、显示名与密码哈希，供账号持久化适配使用并避免输出密码哈希。
 */
package com.kaoyan.ai.persistence.entity;

/**
 * 数据库账户实体；口令哈希不得输出到日志或接口。
 * 兼容账号实体，保存登录名、显示名与密码哈希，供账号持久化适配使用并避免输出密码哈希。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param id 当前操作定位的资源标识，具体资源类型见方法说明
 * @param loginName 账号登录名
 * @param displayName 对外展示名称
 * @param passwordHash 已哈希口令，仅供认证内部使用
 */
public record UserAccount(String id, String loginName, String displayName, String passwordHash) {
  /**
   * 生成对象的安全文本表示，避免将密码哈希等认证秘密写入日志。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override
  public String toString() { // 生成对象的安全文本表示，避免将密码哈希等认证秘密写入日志。
    return "UserAccount[id=" + id + ", loginName=" + loginName + ", passwordHash=REDACTED]";
  }
}
