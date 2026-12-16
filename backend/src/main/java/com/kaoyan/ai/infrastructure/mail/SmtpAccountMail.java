/**
 * 文件说明：账号邮件发送接口的 SMTP 实现，将验证码、邀请等邮件交给 Spring 邮件发送组件。
 */
package com.kaoyan.ai.infrastructure.mail;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.auth.AccountMail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 账号邮件发送接口的 SMTP 实现，将验证码、邀请等邮件交给 Spring 邮件发送组件。
 * <p>主要协作依赖：{@code ObjectProvider<JavaMailSender> senders}。</p>
 */
@Component
public class SmtpAccountMail implements AccountMail {
  private static final Logger log = LoggerFactory.getLogger(SmtpAccountMail.class);

  private final ObjectProvider<JavaMailSender> senders;
  private final String from;

  /**
   * 创建账号邮件异步发送所用执行器，隔离邮件 I/O 与业务处理。
   *
   * @return 处理得到的 {@code ThreadPoolTaskExecutor} 对象，供调用链后续步骤使用
   */
  @Bean("resetMailExecutor")
  static ThreadPoolTaskExecutor resetMailExecutor() { // 创建账号邮件异步发送所用执行器，隔离邮件 I/O 与业务处理。
    var executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("password-reset-mail-");
    return executor;
  }

  /**
   * 创建SmtpAccountMail实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param senders 可选邮件发送器提供器
   * @param from 统计或筛选的起始日期
   * @param host SMTP 或中间件主机地址
   * @param port SMTP 或中间件端口号
   * @param ssl 是否使用隐式 TLS 连接
   * @param starttls 是否在连接后使用 STARTTLS 升级安全通道
   */
  SmtpAccountMail(ObjectProvider<JavaMailSender> senders, @Value("${app.account-mail.from:}") String from,
      @Value("${spring.mail.host:}") String host, @Value("${spring.mail.port:587}") int port,
      @Value("${spring.mail.properties.mail.smtp.ssl.enable:false}") boolean ssl,
      @Value("${spring.mail.properties.mail.smtp.starttls.enable:true}") boolean starttls) { // 初始化SmtpAccountMail，保存依赖或初始数据。
    this.senders = senders;
    this.from = from;
    // 启动时就把「有没有配好邮件通道」讲清楚：否则你只能看到一个 503 和一句通用文案。
    if (senders.getIfAvailable() == null || from.isBlank()) {
      log.warn("邮件通道未配置：spring.mail.host={}，app.account-mail.from={}。"
          + "注册、找回密码、邀请等发信接口会统一返回 503 MAIL_UNAVAILABLE；"
          + "请在 .local-data/mail-local.properties（或环境变量）补齐 APP_SMTP_* 与 APP_MAIL_FROM 后重启后端。",
          host.isBlank() ? "(空)" : host, from.isBlank() ? "(空)" : from);
    } else {
      log.info("邮件通道已就绪：{}:{}，发件人 {}，加密方式 {}", host, port, from,
          ssl ? "隐式 TLS(465)" : (starttls ? "STARTTLS(587)" : "无加密"));
      if (ssl && starttls) {
        log.error("spring.mail 配置冲突：mail.smtp.ssl.enable 与 mail.smtp.starttls.enable 同时为 true。"
            + "用 465 端口时应设 APP_SMTP_SSL=true、APP_SMTP_STARTTLS=false，否则发信必然失败。");
      }
    }
  }

  /**
   * 构造账号邮件并交由 JavaMailSender 发送，将连接或投递失败转换为业务可识别错误。
   *
   * @param address 邮件接收地址或服务地址
   * @param subject 学习科目标识
   * @param body 请求正文或待写入的业务 JSON
   */
  @Override
  public void send(String address, String subject, String body) { // 构造账号邮件并交由 JavaMailSender 发送，将连接或投递失败转换为业务可识别错误。
    JavaMailSender sender = senders.getIfAvailable();
    if (sender == null || from.isBlank()) throw unavailable();
    var message = new SimpleMailMessage();
    message.setFrom(from);
    message.setTo(address);
    message.setSubject(subject);
    message.setText(body);
    try {
      sender.send(message);
    } catch (MailException e) {
      // 必须留痕：不打日志的话，认证失败、超时、DNS 错误在日志里长得一模一样，排查只能靠猜。
      log.warn("发送邮件失败：from={} to={} subject={}，原因：{}", from, address, subject, e.getMessage(), e);
      throw unavailable();
    }
  }

  /**
   * 创建邮件服务不可用错误，便于邀请或验证码流程返回明确状态。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private ApiException unavailable() { // 创建邮件服务不可用错误，便于邀请或验证码流程返回明确状态。
    return new ApiException(503, "MAIL_UNAVAILABLE", "邮件暂时无法发送，请稍后重试");
  }
}
