/**
 * 文件说明：兼容账号仓储，封装账号检索和创建，并协调用户角色相关持久化操作。
 */
package com.kaoyan.ai.persistence.repository;

import com.kaoyan.ai.persistence.entity.UserAccount;
import com.kaoyan.ai.persistence.mapper.UserAccountMapper;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * 账户持久化适配层，SQL 由 MyBatis Mapper 执行。
 * 兼容账号仓储，封装账号检索和创建，并协调用户角色相关持久化操作。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code UserAccountMapper mapper}；{@code com.kaoyan.ai.persistence.mapper.RbacMapper roles}。</p>
 */
@Repository
public class UserAccountRepository {
  private final UserAccountMapper mapper;
  private final com.kaoyan.ai.persistence.mapper.RbacMapper roles;

  /**
   * 创建UserAccountRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   * @param roles 用户角色持久化或角色集合
   */
  public UserAccountRepository(UserAccountMapper mapper, com.kaoyan.ai.persistence.mapper.RbacMapper roles) { // 初始化UserAccountRepository，保存依赖或初始数据。
    this.mapper = mapper;
    this.roles = roles;
  }

  /**
   * 按普通账号登录名检索账号，找不到时返回空结果。
   *
   * @param loginName 账号登录名
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<UserAccount> findByLoginName(String loginName) { // 按普通账号登录名检索账号，找不到时返回空结果。
    return Optional.ofNullable(mapper.findByLoginName(loginName));
  }

  /**
   * 检查指定用户标识在账号表中是否存在。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean existsById(String id) { // 检查指定用户标识在账号表中是否存在。
    return mapper.countById(id) > 0;
  }

  /**
   * 按用户标识查询普通账号，返回持久化账号信息。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<UserAccount> findById(String id) { // 按用户标识查询普通账号，返回持久化账号信息。
    return Optional.ofNullable(mapper.findById(id));
  }

  /**
   * 按旧教师登录名查询对应账号，供历史教师认证兼容。
   *
   * @param loginName 账号登录名
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<UserAccount> findTeacherByLoginName(String loginName) { // 按旧教师登录名查询对应账号，供历史教师认证兼容。
    return Optional.ofNullable(mapper.findTeacherByLoginName(loginName));
  }

  /**
   * 按用户标识查询旧教师账号信息，供历史账号处理使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<UserAccount> findTeacherById(String id) { // 按用户标识查询旧教师账号信息，供历史账号处理使用。
    return Optional.ofNullable(mapper.findTeacherById(id));
  }

  /**
   * 创建教师账号及相应角色或旧教师凭据记录，供兼容账号初始化使用。
   *
   * @param account 从数据库读取的账号记录
   */
  @org.springframework.transaction.annotation.Transactional
  public void createTeacher(UserAccount account) { // 创建教师账号及相应角色或旧教师凭据记录，供兼容账号初始化使用。
    // The common row is the identity referenced by sessions, profiles and business records.
    mapper.insert(new UserAccount(account.id(), "teacher:" + account.id(), account.displayName(), "!TEACHER_LOGIN_ONLY"));
    mapper.insertTeacherCredentials(account);
    roles.grant(account.id(), "TEACHER");
  }

  /**
   * 创建本仓储管理的业务记录，具体关联关系由当前实现维护。
   *
   * @param account 从数据库读取的账号记录
   */
  @org.springframework.transaction.annotation.Transactional
  public void create(UserAccount account) { // 创建本仓储管理的业务记录，具体关联关系由当前实现维护。
    mapper.insert(account);
    roles.grant(account.id(), "STUDENT");
  }
}
