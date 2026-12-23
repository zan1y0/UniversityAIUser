/**
 * 文件说明：账号生命周期服务，协调验证码、密码重置、邀请激活、邮箱变更、管理员引导及安全审计。
 */
package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.*;
import static com.kaoyan.ai.service.auth.AccountInputs.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 账号生命周期服务，协调验证码、密码重置、邀请激活、邮箱变更、管理员引导及安全审计。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code IdentityMapper accounts}；{@code RbacMapper roles}；{@code EmailAuthService auth}；{@code EmailVerificationService codes}；{@code AccountMail mail}；{@code TransactionTemplate tx}；{@code SecureRandom random}；{@code org.springframework.core.task.TaskExecutor resetExecutor}。</p>
 */
@Service
public class AccountLifecycle {
  private static final String PENDING = "PENDING_ACTIVATION";
  private final IdentityMapper accounts;
  private final RbacMapper roles;
  private final EmailAuthService auth;
  private final EmailVerificationService codes;
  private final AccountMail mail;
  private final TransactionTemplate tx;
  private final SecureRandom random = new SecureRandom();
  private final String publicUrl;
  private final org.springframework.core.task.TaskExecutor resetExecutor;

  /**
   * 创建AccountLifecycle实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param accounts 账号查询或持久化依赖
   * @param roles 用户角色持久化或角色集合
   * @param auth 邮箱注册登录业务服务
   * @param codes 候选专业代码集合
   * @param mail 账号验证码及邀请邮件发送接口
   * @param manager Spring 事务管理器，用于以编程方式建立数据库事务边界
   * @param publicUrl 构造邀请邮件链接使用的公开站点地址
   * @param resetExecutor 密码重置邮件执行器
   * @param environment Spring 当前运行环境及激活配置
   */
  public AccountLifecycle(IdentityMapper accounts, RbacMapper roles, EmailAuthService auth,
      EmailVerificationService codes, AccountMail mail, PlatformTransactionManager manager,
      @Value("${app.account-mail.public-url:http://localhost:5173}") String publicUrl,
      @org.springframework.beans.factory.annotation.Qualifier("resetMailExecutor")
      org.springframework.core.task.TaskExecutor resetExecutor,
      org.springframework.core.env.Environment environment) { // 初始化AccountLifecycle，保存依赖或初始数据。
    this.accounts = accounts;
    this.roles = roles;
    this.auth = auth;
    this.codes = codes;
    this.mail = mail;
    this.tx = new TransactionTemplate(manager);
    this.resetExecutor = resetExecutor;
    var url = java.net.URI.create(publicUrl);
    if (url.getHost() == null || url.getUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null
        || !("https".equals(url.getScheme()) || (!environment.matchesProfiles("prod") && "http".equals(url.getScheme())
        && java.util.Set.of("localhost","127.0.0.1").contains(url.getHost()))))
      throw new IllegalArgumentException("账号邮件地址必须使用可信 HTTPS URL");
    this.publicUrl = publicUrl.replaceAll("/+$", "");
  }

  /**
   * 根据验证码用途校验邮箱与账号条件，调度验证码发送并限制不适用的账号状态。
   * <p>业务拒绝：MAIL_UNAVAILABLE：邮件服务繁忙，请稍后重试。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param ip 请求来源地址，用于发送或登录频率限制
   * @return 面向用户的中文提示，说明验证码是否已发送或仅在账号存在时发送
   */
  public String requestCode(JsonNode body, String ip) { // 根据验证码用途校验邮箱与账号条件，调度验证码发送并限制不适用的账号状态。
    fields(body, "email", "purpose", "token");
    String purpose = string(body, "purpose");
    if ("ACTIVATE".equals(purpose)) {
      var invite = validInvitation(string(body, "token"));
      String mailbox = (String) invite.get("email");
      codes.reserve(mailbox, ip);
      codes.send(EmailVerificationService.Purpose.ACTIVATE, mailbox, (String) invite.get("digest"));
      return "验证码已发送，请查收邮箱";
    }
    String mailbox = email(string(body, "email"));
    require("REGISTER".equals(purpose) || "RESET".equals(purpose), "验证码用途无效");
    if ("REGISTER".equals(purpose) && accounts.byEmail(mailbox) != null)
      throw new ApiException(409, "ACCOUNT_EXISTS", "该邮箱已注册，请直接登录");
    codes.reserve(mailbox, ip);
    if ("RESET".equals(purpose)) {
      try {
        resetExecutor.execute(() -> deliverReset(mailbox, accounts.byEmail(mailbox)));
      } catch (org.springframework.core.task.TaskRejectedException e) {
        throw new ApiException(503, "MAIL_UNAVAILABLE", "邮件服务繁忙，请稍后重试");
      }
      // 为防止账号枚举，重置密码对未注册邮箱同样返回受理；提示文案明确“仅当邮箱已注册才发送”。
      return "如果该邮箱已注册，验证码将发送至该邮箱，请注意查收";
    }
    codes.send(EmailVerificationService.Purpose.REGISTER, mailbox, "");
    return "验证码已发送，请查收邮箱";
  }

  /**
   * 发送密码重置验证码，统一处理发送流程以控制账号状态信息暴露。
   *
   * @param mailbox 规范化后的邮箱地址
   * @param existing 已经存在的账号或资源记录
   */
  private void deliverReset(String mailbox, EmailAccount existing) { // 发送密码重置验证码，统一处理发送流程以控制账号状态信息暴露。
    if (existing == null || !existing.enabled()) return;
    try {
      codes.send(EmailVerificationService.Purpose.RESET, mailbox, resetScope(existing));
    } catch (ApiException e) {
      org.slf4j.LoggerFactory.getLogger(AccountLifecycle.class).warn("密码找回邮件投递失败，状态码 {}", e.code());
    }
  }

  /**
   * 消费密码重置挑战，更新密码哈希和认证版本，并撤销旧会话使密码变更生效。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   */
  @Transactional(noRollbackFor = EmailVerificationService.InvalidCode.class)
  public void reset(JsonNode body) { // 消费密码重置挑战，更新密码哈希和认证版本，并撤销旧会话使密码变更生效。
    fields(body, "email", "code", "password", "confirmPassword");
    String mailbox = email(string(body, "email"));
    String password = password(body);
    EmailAccount existing = accounts.byEmail(mailbox);
    if (existing == null) throw new EmailVerificationService.InvalidCode();
    existing = accounts.lockUser(existing.id());
    if (!existing.enabled() || !mailbox.equals(existing.email())) throw new EmailVerificationService.InvalidCode();
    codes.consume(EmailVerificationService.Purpose.RESET, mailbox, resetScope(existing), string(body, "code"));
    accounts.changePassword(existing.id(), auth.hash(password));
    accounts.revokeTokens(existing.id());
  }

  /**
   * 已登录用户修改密码：校验当前密码后更新密码哈希，并撤销该账号全部旧凭证。
   * <p>事务边界：在 Spring 管理的事务中执行，密码更新与旧会话撤销保持原子性。</p>
   *
   * @param user 当前登录用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param trace 请求追踪标识，供日志和审计关联
   */
  @Transactional
  public void changePassword(String user, JsonNode body, String trace) { // 校验当前密码后更新密码哈希并撤销全部旧凭证。
    fields(body, "currentPassword", "password", "confirmPassword");
    var account = accounts.lockUser(user);
    String current = credential(body, "currentPassword");
    if (account == null || !account.enabled() || !auth.matchesStored(account, current))
      throw new ApiException(401, "INVALID_CREDENTIALS", "当前密码不正确");
    String password = password(body);
    require(!password.equals(current), "新密码不能与当前密码相同");
    accounts.changePassword(account.id(), auth.hash(password));
    accounts.revokeTokens(account.id());
    audit(account.id(), "PASSWORD_CHANGED", account.id(), null, null, "用户主动修改密码", trace);
  }

  /**
   * 根据账号当前状态生成重置挑战作用域，避免账号变化后复用旧验证码。
   *
   * @param account 从数据库读取的账号记录
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String resetScope(EmailAccount account) { // 根据账号当前状态生成重置挑战作用域，避免账号变化后复用旧验证码。
     return account.id() + ":" + account.authVersion(); }

  /**
   * 检查邀请令牌并返回激活页需要的邀请信息，不执行激活写入。
   *
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode invitation(String token) { // 检查邀请令牌并返回激活页需要的邀请信息，不执行激活写入。
    var invite = validInvitation(token);
    return obj("email", invite.get("email"), "legacy", "BIND".equals(invite.get("purpose")),
        "bootstrap", "BOOTSTRAP".equals(invite.get("purpose")));
  }

  /**
   * 锁定并核对邀请，校验密码或历史身份后激活账号，按邀请用途处理管理员角色并记录审计。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   */
  @Transactional(noRollbackFor = EmailVerificationService.InvalidCode.class)
  public void activate(JsonNode body) { // 锁定并核对邀请，校验密码或历史身份后激活账号，按邀请用途处理管理员角色并记录审计。
    fields(body, "token", "code", "password", "confirmPassword", "legacyPassword");
    String password = password(body);
    String token = string(body, "token");
    var first = validInvitation(token);
    if ("BOOTSTRAP".equals(first.get("purpose"))) accounts.lock(1);
    var user = accounts.lockUser((String) first.get("userId"));
    var invite = checkedInvitation(accounts.lockInvitationByToken(digest(token)));
    String mailbox = (String) invite.get("email");
    boolean binding = "BIND".equals(invite.get("purpose"));
    boolean bootstrap = "BOOTSTRAP".equals(invite.get("purpose"));
    if (user == null || !PENDING.equals(user.status())
        || (binding ? user.email() != null : !mailbox.equals(user.email()))) throw invalidInvite();
    if ((binding && !auth.matchesLegacy(user, credential(body,"legacyPassword")))
        || (bootstrap && !auth.matchesStored(user, credential(body,"legacyPassword"))))
      codes.reject(EmailVerificationService.Purpose.ACTIVATE, mailbox, (String) invite.get("digest"));
    codes.consume(EmailVerificationService.Purpose.ACTIVATE, mailbox, (String) invite.get("digest"), string(body, "code"));
    try {
      if (accounts.activate(user.id(), mailbox, auth.hash(password)) != 1) throw invalidInvite();
    } catch (DuplicateKeyException e) {
      throw ApiException.state("邮箱已被占用，请联系管理员处理");
    }
    accounts.removeInvitation(user.id());
    accounts.revokeTokens(user.id());
    if (bootstrap) {
      roles.grant(user.id(), "ADMIN");
      accounts.completeBootstrap(user.id());
    } else if (!binding) auth.createProfile(user.id(), mailbox, user.displayName());
    audit(user.id(), bootstrap ? "ADMIN_BOOTSTRAPPED" : "ACCOUNT_ACTIVATED",
        user.id(), PENDING, "ENABLED", "邮箱验证", id());
  }

  /**
   * 在首次引导状态和管理锁保护下准备管理员邀请，避免重复初始化已有管理员。
   *
   * @param rawEmail 尚未规范化的邮箱输入
   * @param rawPassword 尚未校验或哈希的口令输入
   * @param displayName 对外展示名称
   */
  void bootstrap(String rawEmail, String rawPassword, String displayName) { // 在首次引导状态和管理锁保护下准备管理员邀请，避免重复初始化已有管理员。
    if (accounts.bootstrapCompleted()) return;
    String mailbox = email(rawEmail);
    String password = password(obj("password", rawPassword, "confirmPassword", rawPassword));
    String token = newToken();
    String hash = digest(token);
    String trace = id();
    String user = tx.execute(status -> {
      accounts.lock(1);
      if (accounts.bootstrapCompleted()) return null;
      String pending = accounts.bootstrap();
      if (pending == null) {
        if (accounts.invitationOwner(mailbox) != null)
          throw new IllegalStateException("首位管理员邮箱已被其他邀请占用");
        pending = id();
        auth.insert(pending, mailbox, name(displayName), auth.hash(password), PENDING, false, false);
        accounts.reserveBootstrap(pending);
      } else {
        var account = accounts.lockUser(pending);
        if (accounts.bootstrapCompleted()) return null;
        if (!mailbox.equals(account.email()) || !auth.matchesStored(account, password))
          throw new IllegalStateException("首位管理员的待验证初始化配置不匹配");
        var invite = accounts.invitationByUser(pending);
        if (invite != null && !"FAILED".equals(invite.get("status")) && expires(invite).isAfter(Instant.now()))
          return null;
      }
      codes.reserve(mailbox, "admin-bootstrap");
      accounts.removeInvitation(pending);
      accounts.addInvitation(pending, mailbox, hash, "BOOTSTRAP", Timestamp.from(Instant.now().plusSeconds(86400)));
      return pending;
    });
    if (user != null && !deliverInvitation(mailbox, user, token, hash, null, "受控运维初始化", trace))
      throw new IllegalStateException("管理员初始化邮件投递失败；检查邮件配置后重试");
  }

  /**
   * 创建或更新教师、历史绑定等邀请，维护待激活账号、角色、摘要与有效期，并安排邮件投递。
   * <p>业务拒绝：ACCOUNT_EXISTS：该邮箱已被占用。</p>
   *
   * @param userId 用户 ID
   * @param newEmail 待验证的新邮箱
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param actor 执行管理动作的用户 ID
   * @param reason 管理员操作原因或风险解释
   * @param trace 请求追踪标识，供日志和审计关联
   * @param source 请求来源、数据来源或推理来源标识
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public Object issueInvitation(String userId, String newEmail, String name, String purpose,
      String actor, String reason, String trace, String source) { // 创建或更新教师、历史绑定等邀请，维护待激活账号、角色、摘要与有效期，并安排邮件投递。
    String mailbox;
    if (newEmail == null) {
      var previous = accounts.invitationByUser(userId);
      if (previous == null) throw ApiException.missing();
      mailbox = (String) previous.get("email");
      purpose = (String) previous.get("purpose");
    } else mailbox = email(newEmail);
    if (userId == null && accounts.byEmail(mailbox) != null)
      throw new ApiException(409, "ACCOUNT_EXISTS", "该邮箱已被占用");
    final String kind = purpose;
    String reserved = accounts.invitationOwner(mailbox);
    if (reserved != null && !reserved.equals(userId))
      throw ApiException.state("该候选邮箱已被另一条邀请占用，请管理员核对");
    codes.reserve(mailbox, source);
    String token = newToken();
    String digest = digest(token);
    String user = userId == null ? id() : userId;
    tx.executeWithoutResult(status -> {
      accounts.lock(1);
      String owner = accounts.invitationOwner(mailbox);
      if (owner != null && !owner.equals(user))
        throw ApiException.state("该候选邮箱已被另一条邀请占用，请管理员核对");
      if (userId == null) {
        auth.insert(user, mailbox, name(name), "!PENDING", PENDING, false, false);
        roles.grant(user, "TEACHER");
      } else {
        var account = accounts.lockUser(user);
        if (account == null || !PENDING.equals(account.status())) throw invalidInvite();
        if (newEmail == null) {
          var current = accounts.invitationByUser(user);
          if (current == null || !mailbox.equals(current.get("email")) || !kind.equals(current.get("purpose")))
            throw invalidInvite();
        } else if (account.email() != null || accounts.byEmail(mailbox) != null
            || roles.roles(user).contains("ADMIN")) {
          throw ApiException.state("历史账号或候选邮箱不可绑定");
        }
      }
      accounts.removeInvitation(user);
      accounts.addInvitation(user, mailbox, digest, kind, Timestamp.from(Instant.now().plusSeconds(86400)));
      audit(actor, userId == null ? "TEACHER_CREATED" : "INVITATION_ISSUED", user,
          null, "PENDING", reason, trace);
    });
    boolean sent = deliverInvitation(mailbox, user, token, digest, actor, reason, trace);
    return obj("id", user, "deliveryStatus", sent ? "SENT" : "FAILED");
  }

  /**
   * 生成安全随机邀请令牌，原文用于邮件链接，数据库仅保存摘要。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String newToken() { // 生成安全随机邀请令牌，原文用于邮件链接，数据库仅保存摘要。
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /**
   * 发送邀请邮件并更新投递结果，失败时保留可重发状态。
   *
   * @param mailbox 规范化后的邮箱地址
   * @param user 当前用户或记录所属用户的 ID
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @param actor 执行管理动作的用户 ID
   * @param reason 管理员操作原因或风险解释
   * @param trace 请求追踪标识，供日志和审计关联
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private boolean deliverInvitation(String mailbox, String user, String token, String digest,
      String actor, String reason, String trace) { // 发送邀请邮件并更新投递结果，失败时保留可重发状态。
    boolean sent;
    try {
      mail.send(mailbox, "研途 AI 账号激活邀请", "请在24小时内打开链接并验证邮箱："
          + publicUrl + "/activate#token=" + token);
      sent = true;
    } catch (ApiException e) {
      sent = false;
    }
    final String delivery = sent ? "SENT" : "FAILED";
    tx.executeWithoutResult(status -> {
      if (accounts.delivery(digest, delivery) == 1)
        audit(actor, "INVITATION_DELIVERY", user, "PENDING", delivery, reason, trace);
    });
    return sent;
  }

  /**
   * 为当前用户请求新邮箱变更验证码，检查目标邮箱可用性并限制发送。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param ip 请求来源地址，用于发送或登录频率限制
   */
  public void sendChange(String user, JsonNode body, String ip) { // 为当前用户请求新邮箱变更验证码，检查目标邮箱可用性并限制发送。
    fields(body, "email", "currentPassword");
    var account = accounts.byId(user);
    auth.verifyPassword(account, credential(body, "currentPassword"));
    String mailbox = email(string(body, "email"));
    if (accounts.byEmail(mailbox) != null) throw ApiException.state("该邮箱已被占用");
    codes.reserve(mailbox, ip);
    codes.send(EmailVerificationService.Purpose.CHANGE, mailbox, resetScope(account));
  }

  /**
   * 消费新邮箱验证挑战，在事务内更新账号邮箱和认证版本并撤销旧凭证。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param trace 请求追踪标识，供日志和审计关联
   */
  @Transactional(noRollbackFor = EmailVerificationService.InvalidCode.class)
  public void changeEmail(String user, JsonNode body, String trace) { // 消费新邮箱验证挑战，在事务内更新账号邮箱和认证版本并撤销旧凭证。
    fields(body, "email", "currentPassword", "code");
    var account = accounts.lockUser(user);
    auth.verifyPassword(account, credential(body, "currentPassword"));
    String mailbox = email(string(body, "email"));
    codes.consume(EmailVerificationService.Purpose.CHANGE, mailbox, resetScope(account), string(body, "code"));
    try {
      accounts.changeEmail(user, mailbox);
    } catch (DuplicateKeyException e) {
      throw ApiException.state("该邮箱已被占用");
    }
    accounts.revokeTokens(user);
    audit(user, "EMAIL_CHANGED", user, null, null, "用户验证新邮箱", trace);
    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
        new org.springframework.transaction.support.TransactionSynchronization() {
          /**
           * 注册事务提交后动作，避免在数据库回滚时提前发送邮件或执行外部副作用。
           */
          @Override public void afterCommit() { // 注册事务提交后动作，避免在数据库回滚时提前发送邮件或执行外部副作用。
            try { mail.send(account.email(), "研途 AI 邮箱变更通知", "账号绑定邮箱已更换。"); }
            catch (ApiException e) {
              org.slf4j.LoggerFactory.getLogger(AccountLifecycle.class).warn("原邮箱变更通知发送失败");
            }
          }
        });
  }

  /**
   * 检查邀请记录与过期时间是否仍满足使用条件，供邀请流程判断。
   *
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private Map<String,Object> validInvitation(String token) { // 检查邀请记录与过期时间是否仍满足使用条件，供邀请流程判断。
    if (!token.matches("[A-Za-z0-9_-]{43}")) throw invalidInvite();
    return checkedInvitation(accounts.invitationByToken(digest(token)));
  }

  /**
   * 查询并严格检查邀请令牌对应记录，不可用时返回统一邀请失效错误。
   *
   * @param invite 待验证或投递的账号邀请记录
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  private Map<String,Object> checkedInvitation(Map<String,Object> invite) { // 查询并严格检查邀请令牌对应记录，不可用时返回统一邀请失效错误。
    if (invite == null || !"SENT".equals(invite.get("status"))
        || !expires(invite).isAfter(Instant.now())) throw invalidInvite();
    return invite;
  }

  /**
   * 解析邀请记录中的到期时间，供有效期检查与展示使用。
   *
   * @param invite 待验证或投递的账号邀请记录
   * @return 处理得到的 {@code Instant} 对象，供调用链后续步骤使用
   */
  private Instant expires(Map<String,Object> invite) { // 解析邀请记录中的到期时间，供有效期检查与展示使用。
    return ((Timestamp) invite.get("expiresAt")).toInstant();
  }

  /**
   * 生成安全审计记录，保存操作者、目标、动作、前后值、原因和请求追踪标识。
   *
   * @param actor 执行管理动作的用户 ID
   * @param action 记录到安全审计中的管理动作编码
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @param before 分页消息游标或变更前值
   * @param after 已读取事件游标或变更后值
   * @param reason 管理员操作原因或风险解释
   * @param trace 请求追踪标识，供日志和审计关联
   */

  void audit(String actor, String action, String target, String before, String after, String reason, String trace) {
    // 生成安全审计记录，保存操作者、目标、动作、前后值、原因和请求追踪标识。
//    调用 AccountLifecycle.audit，通过 IdentityMapper.audit 对应的 SQL 插入 security_audit 表
    accounts.audit(id(), actor, action, target, before, after, reason, trace);
  }

  /**
   * 构造邀请无效或已过期的统一业务异常。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  private static ApiException invalidInvite() { // 构造邀请无效或已过期的统一业务异常。
    return new ApiException(422, "INVALID_INVITATION", "邀请无效、已过期或已使用");
  }

  /**
   * 对邀请令牌计算摘要，供数据库检索和验证，避免持久化令牌原文。
   *
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String digest(String token) { // 对邀请令牌计算摘要，供数据库检索和验证，避免持久化令牌原文。
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
