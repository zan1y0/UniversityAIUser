/**
 * 文件说明：邮箱账号行映射，保存用户身份、密码哈希、验证状态及认证版本，并提供账号可用性判断。
 */
package com.kaoyan.ai.model.auth.dto.projection;

import java.time.Instant;

/**
 * 邮箱账号行映射，保存用户身份、密码哈希、验证状态及认证版本，并提供账号可用性判断。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param id 账号用户 ID，与角色、会话及私有业务数据保持关联
 * @param email 待查询、注册、验证或变更的邮箱
 * @param displayName 对外展示名称
 * @param passwordHash 已哈希口令，仅供认证内部使用
 * @param status 账号业务状态编码，由 enabled() 结合邮箱验证时间判断是否可登录
 * @param verifiedAt 邮箱完成验证的时刻，未验证时为空
 * @param authVersion 账号认证版本，变更后旧会话失效
 * @param version 管理端乐观锁版本，每次账号资料或状态变更递增
 */
public record EmailAccount(String id, String email, String displayName, String passwordHash,
    String status, Instant verifiedAt, long authVersion, long version) {
  /**
   * 根据当前对象的状态判断是否可用，供认证或模型调用前检查。
   *
   * @return 账号状态为 ENABLED 且邮箱已验证时为 true，否则为 false
   */
  public boolean enabled() { // 根据当前对象的状态判断是否可用，供认证或模型调用前检查。
     return "ENABLED".equals(status) && verifiedAt != null; }

  /**
   * 生成对象的安全文本表示，避免将密码哈希等认证秘密写入日志。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override public String toString() { // 生成对象的安全文本表示，避免将密码哈希等认证秘密写入日志。
     return "EmailAccount[id=" + id + ", status=" + status + "]"; }
}
