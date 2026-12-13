/**
 * 文件说明：账号邮件发送接口，隔离验证码和邀请等业务与具体 SMTP 发送实现。
 */
package com.kaoyan.ai.service.auth;

/**
 * 账号邮件发送接口，隔离验证码和邀请等业务与具体 SMTP 发送实现。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
public interface AccountMail {
  /**
   * 向指定邮箱发送账号业务邮件，由实现决定 SMTP 投递方式，并把失败交给业务层处理。
   *
   * @param address 邮件接收地址或服务地址
   * @param subject 学习科目标识
   * @param body 请求正文或待写入的业务 JSON
   */
  void send(String address, String subject, String body); // 向指定邮箱发送账号业务邮件，由实现决定 SMTP 投递方式，并把失败交给业务层处理。
}
