/**
 * 文件说明：RBAC 身份权限校验服务，验证账号状态和认证版本，确认当前角色归属并读取该角色的实时权限。
 */
package com.kaoyan.ai.service.auth.impl;

import com.kaoyan.ai.service.auth.PermissionService;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import java.util.List;
import org.springframework.stereotype.Service;
//查询角色、查询权限、校验角色归属
/**
 * RBAC 身份权限校验服务，验证账号状态和认证版本，确认当前角色归属并读取该角色的实时权限。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RbacMapper mapper}；{@code IdentityMapper identities}。</p>
 */
@Service("permissionService")
public class PermissionServiceImpl implements PermissionService {
  private final RbacMapper mapper;
  private final IdentityMapper identities;
  /**
   * 创建PermissionService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   * @param identities 邮箱身份持久化依赖
   */
  public PermissionServiceImpl(RbacMapper mapper, IdentityMapper identities) { // 初始化PermissionService，保存依赖或初始数据。
    this.mapper = mapper;
    this.identities = identities;
  }
  /**
   * 按用户 ID 实时查询已授予的角色编码，结果用于角色选择和角色归属校验。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 用户当前已授予的角色编码列表；不代表当前角色的权限集合
   */
  public List<String> roles(String user) { // 按用户 ID 实时查询已授予的角色编码，结果用于角色选择和角色归属校验。
     return mapper.roles(user); }//查询角色、查询权限、校验角色归属
  /**
   * 按角色编码实时查询权限编码；仅返回该角色权限，不合并用户的其他角色。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 指定角色绑定的权限编码列表，不合并其他角色
   */
  public List<String> permissions(String role) { // 按角色编码实时查询权限编码。
     return mapper.permissions(role); }
  /**
   * 确认用户已被授予所选角色；角色为空或未授予时抛出 403 ROLE_NOT_ASSIGNED。
   * <p>业务拒绝：ROLE_NOT_ASSIGNED：该账号未分配所选角色。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   */
  public void requireRole(String user,String role) { // 确认用户已被授予所选角色。
    if (role == null || !roles(user).contains(role))
      throw new ApiException(403,"ROLE_NOT_ASSIGNED","该账号未分配所选角色");
  }

  /**
   * 校验账号存在且启用、认证版本一致以及角色归属，再返回当前角色权限；身份失效返回 401。
   * <p>业务拒绝：UNAUTHENTICATED：登录已失效，请重新登录。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @return 通过身份和角色检查后的当前角色权限列表；校验失败抛出业务异常
   */
  public List<String> validate(String user, String role, Object version) { // 校验账号存在且启用、认证版本一致以及角色归属，再返回当前角色权限。
    var account = user == null ? null : identities.byId(user);
    if (account == null || !account.enabled() || !(version instanceof Number number)
        || account.authVersion() != number.longValue())
      throw new ApiException(401,"UNAUTHENTICATED","登录已失效，请重新登录");
    requireRole(user, role);
    return permissions(role);
  }
}
