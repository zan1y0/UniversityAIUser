/**
 * 文件说明：邮箱验证服务，生成和发送验证码，限制发送及校验尝试，并在业务事务内消费验证挑战。
 */
package com.kaoyan.ai.service.auth;

import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.persistence.mapper.EmailChallengeMapper;
import com.kaoyan.ai.persistence.mapper.IdentityMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 邮箱验证服务，生成和发送验证码，限制发送及校验尝试，并在业务事务内消费验证挑战。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code IdentityMapper identities}；{@code EmailChallengeMapper challenges}；{@code AccountMail mail}；{@code TransactionTemplate transaction}；{@code SecureRandom random}。</p>
 */
@Service
public class EmailVerificationService {
  /**
   * 邮箱验证用途枚举，用于隔离注册、重置密码和邮箱变更挑战。
   */
  public enum Purpose { REGISTER, RESET, ACTIVATE, BIND, CHANGE }
  /**
   * 验证码消费失败异常，供事务边界区分应保留的失败尝试计数。
   */
  public static final class InvalidCode extends ApiException {
    /**
     * 创建InvalidCode实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
     */
    InvalidCode() { // 初始化InvalidCode，保存依赖或初始数据。
       super(422, "INVALID_CODE", "验证码无效、已过期或尝试次数过多"); }
  }

  private final IdentityMapper identities;
  private final EmailChallengeMapper challenges;
  private final AccountMail mail;
  private final TransactionTemplate transaction;
  private final SecureRandom random = new SecureRandom();
  private final byte[] secret;

  /**
   * 创建EmailVerificationService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param identities 邮箱身份持久化依赖
   * @param challenges 邮箱验证挑战持久化接口
   * @param mail 账号验证码及邀请邮件发送接口
   * @param manager Spring 事务管理器，用于以编程方式建立数据库事务边界
   * @param environment Spring 当前运行环境及激活配置
   * @param configuredSecret 配置的验证码摘要密钥
   */
  EmailVerificationService(IdentityMapper identities, EmailChallengeMapper challenges, AccountMail mail,
      PlatformTransactionManager manager, Environment environment,
      @Value("${app.account-mail.code-secret:}") String configuredSecret) { // 初始化EmailVerificationService，保存依赖或初始数据。
    this.identities = identities;
    this.challenges = challenges;
    this.mail = mail;
    this.transaction = new TransactionTemplate(manager);
    if (configuredSecret.isBlank()) {
      if (environment.matchesProfiles("prod")) throw new IllegalStateException("生产环境需配置邮箱验证密钥");
      secret = new byte[32];
      random.nextBytes(secret);
    } else {
      secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
      if (secret.length < 32) throw new IllegalStateException("邮箱验证密钥至少32字节");
    }
  }

  /**
   * 按邮箱和来源预留发送配额，协调验证码发送限流的持久化计数。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @param source 请求来源、数据来源或推理来源标识
   */
  public void reserve(String email, String source) { // 按邮箱和来源预留发送配额，协调验证码发送限流的持久化计数。
    long now = Instant.now().getEpochSecond();
    transaction.executeWithoutResult(status -> {
      identities.lock(2);
      String recipient = "email:" + digest(email);
      String ip = "ip:" + digest(source);
      bucket(recipient, 60, 1, now);
      // The second window enforces a rolling 60-second gap across minute boundaries.
      Integer last = challenges.count(recipient, 1, 0);
      int current = (int) (now - 1_700_000_000);
      if (last != null && current - last < 60) throw limited();
      if (last == null) challenges.createBucket(recipient, 1, 0);
      challenges.setCount(recipient, 1, 0, current);
      bucket(recipient, 3600, 5, now);
      bucket(recipient, 86400, 10, now);
      bucket(ip, 3600, 30, now);
      bucket(ip, 86400, 100, now);
    });
  }

  /**
   * 按时间窗口和业务键构造限流桶标识，隔离邮箱与来源等不同限制范围。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param period 统计或时间窗口范围
   * @param limit 允许返回的最大条数
   * @param now 本次处理采用的当前时刻
   */
  private void bucket(String key, int period, int limit, long now) { // 按时间窗口和业务键构造限流桶标识，隔离邮箱与来源等不同限制范围。
    long start = now - now % period;
    Integer count = challenges.count(key, period, start);
    if (count != null && count >= limit) throw limited();
    if (count == null) challenges.createBucket(key, period, start);
    challenges.increment(key, period, start);
  }

  /**
   * 检查发送配额是否达到限制，超限时返回可重试的限流错误。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private ApiException limited() { // 检查发送配额是否达到限制，超限时返回可重试的限流错误。
    return new ApiException(429, "EMAIL_RATE_LIMITED", "邮件请求过于频繁，请稍后再试");
  }

  /**
   * 生成验证码并保存摘要、用途和有效期，通过邮件接口发送；限制重复发送及来源频率。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   */
  public void send(Purpose purpose, String email, String scope) { // 生成验证码并保存摘要、用途和有效期，通过邮件接口发送。
    String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    transaction.executeWithoutResult(status -> {
      identities.lock(2);
      challenges.remove(purpose.name(), email, scope);
      challenges.add(purpose.name(), email, scope, codeDigest(purpose, email, scope, code),
          Timestamp.from(Instant.now().plusSeconds(300)));
    });
    try {
      mail.send(email, "研途 AI 邮箱验证码", "验证码为 " + code + "，5 分钟内有效，请勿转发。");
    } catch (ApiException e) {
      transaction.executeWithoutResult(status -> {
        identities.lock(2);
        var challenge = challenges.find(purpose.name(), email, scope);
        if (challenge != null && challenge.digest().equals(codeDigest(purpose, email, scope, code)))
          challenges.remove(purpose.name(), email, scope);
      });
      throw e;
    }
  }

  /**
   * Caller runs in the transaction that applies the verified operation.
   * 记录指定验证用途、邮箱和作用域的失败尝试，限制暴力猜测验证码。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   */
  public void reject(Purpose purpose, String email, String scope) { // Caller runs in the transaction that applies the verified operation. 记录指定验证用途、邮箱和作用域的失败尝试，限制暴力猜测验证码。
    identities.lock(2);
    var challenge = challenges.find(purpose.name(), email, scope);
    if (challenge != null && challenge.failures() < 5) challenges.fail(purpose.name(), email, scope);
    throw new InvalidCode();
  }

  /**
   * 校验挑战用途、作用域、有效期及剩余尝试次数，成功后删除挑战以阻止重复使用。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   * @param code 业务错误码或待验证编码
   */
  public void consume(Purpose purpose, String email, String scope, String code) { // 校验挑战用途、作用域、有效期及剩余尝试次数，成功后删除挑战以阻止重复使用。
    identities.lock(2);
    var challenge = challenges.find(purpose.name(), email, scope);
    if (challenge == null || challenge.failures() >= 5 || !challenge.expires().toInstant().isAfter(Instant.now()))
      throw new InvalidCode();
    if (!MessageDigest.isEqual(challenge.digest().getBytes(StandardCharsets.US_ASCII),
        codeDigest(purpose, email, scope, code).getBytes(StandardCharsets.US_ASCII))) {
      challenges.fail(purpose.name(), email, scope);
      throw new InvalidCode();
    }
    challenges.remove(purpose.name(), email, scope);
  }

  /**
   * 定时清理过期挑战及发送配额记录，控制验证数据规模。
   * <p>调度触发：{@code fixedDelay = 3600000}。</p>
   */
  @Scheduled(fixedDelay = 3600000)
  public void cleanup() { // 定时清理过期挑战及发送配额记录，控制验证数据规模。
    Instant now = Instant.now();
    transaction.executeWithoutResult(status -> {
      identities.lock(2);
      challenges.cleanQuota(now.minusSeconds(172800).getEpochSecond());
      challenges.cleanChallenges(Timestamp.from(now));
    });
  }

  /**
   * 将验证码与业务作用域组合后计算摘要，避免跨用途使用相同验证码。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   * @param code 业务错误码或待验证编码
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String codeDigest(Purpose purpose, String email, String scope, String code) { // 将验证码与业务作用域组合后计算摘要，避免跨用途使用相同验证码。
    return digest(purpose.name() + "\n" + email + "\n" + scope + "\n" + code);
  }

  /**
   * 计算验证流程需要的加密摘要，用于挑战比对及作用域标识。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String digest(String value) { // 计算验证流程需要的加密摘要，用于挑战比对及作用域标识。
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret, "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
