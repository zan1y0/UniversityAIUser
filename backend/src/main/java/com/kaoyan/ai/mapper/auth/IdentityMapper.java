/**
 * 文件说明：邮箱身份和管理功能 MyBatis 接口，访问账号、角色权限目录、邀请、管理锁及安全审计等数据。
 */
package com.kaoyan.ai.mapper.auth;

import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 邮箱身份和管理功能 MyBatis 接口，访问账号、角色权限目录、邀请、管理锁及安全审计等数据。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/auth/IdentityMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface IdentityMapper {
  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 email。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @return SQL 查询或写入的返回值（{@code EmailAccount}）；未匹配时的空值由调用方按业务处理
   */
  EmailAccount byEmail(String email); // 查询app_users记录。
  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code EmailAccount}）；未匹配时的空值由调用方按业务处理
   */
  EmailAccount byId(String id); // 查询app_users记录。
  /**
   * 查询app_users记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code EmailAccount}）；未匹配时的空值由调用方按业务处理
   */
  EmailAccount lockUser(String id); // 查询app_users记录。
  /**
   * 查询teacher_accounts记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String legacyTeacherHash(String id); // 查询teacher_accounts记录。
  /**
   * 更新app_users记录。SQL 绑定条件或写入字段包含 email、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int markDevelopmentAccount(@Param("id") String id, @Param("email") String email); // 更新app_users记录。
  /**
   * 查询identity_locks记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code int}）；未匹配时的空值由调用方按业务处理
   */
  int lock(int id); // 查询identity_locks记录。
  /**
   * 写入app_users记录。SQL 绑定条件或写入字段包含 id、email、name、hash、status、verified、terms。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param hash 已计算的口令或令牌摘要
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param verified 是否已完成邮箱验证
   * @param terms 是否已接受用户协议
   */
  void insertAccount(@Param("id") String id, @Param("email") String email, @Param("name") String name,
      @Param("hash") String hash, @Param("status") String status, @Param("verified") boolean verified,
      @Param("terms") boolean terms); // 写入app_users记录。
  /**
   * 更新app_users记录。同步递增版本字段。SQL 绑定条件或写入字段包含 email、hash、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @param hash 已计算的口令或令牌摘要
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int activate(@Param("id") String id, @Param("email") String email, @Param("hash") String hash); // 更新app_users记录。
  /**
   * 更新app_users记录。同步递增版本字段。SQL 绑定条件或写入字段包含 email、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int changeEmail(@Param("id") String id, @Param("email") String email); // 更新app_users记录。
  /**
   * 更新app_users记录。同步递增版本字段。SQL 绑定条件或写入字段包含 hash、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param hash 已计算的口令或令牌摘要
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int changePassword(@Param("id") String id, @Param("hash") String hash); // 更新app_users记录。
  /**
   * 更新app_users记录。同步递增版本字段。SQL 绑定条件或写入字段包含 status、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int changeStatus(@Param("id") String id, @Param("status") String status); // 更新app_users记录。
  /**
   * 更新app_users记录。SQL 绑定条件或写入字段包含 name、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int renameUser(@Param("id") String id, @Param("name") String name); // 更新app_users记录。
  /**
   * 更新app_users记录。同步递增版本字段。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  void bumpVersion(String id); // 更新app_users记录。
  /**
   * 删除auth_tokens记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  void revokeTokens(String id); // 删除auth_tokens记录。
  /**
   * 删除未激活的占位账号记录，释放邮箱占用。
   *
   * @param id 当前操作定位的资源标识，具体为待清理账号的用户 ID
   */
  void deleteAccount(String id); // 删除app_users记录。
  /**
   * 查询admin_bootstrap记录。
   *
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String bootstrap(); // 查询admin_bootstrap记录。
  /**
   * 查询admin_bootstrap记录。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  boolean bootstrapCompleted(); // 查询admin_bootstrap记录。
  /**
   * 更新admin_bootstrap记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int reserveBootstrap(@Param("id") String id); // 更新admin_bootstrap记录。
  /**
   * 更新admin_bootstrap记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  void completeBootstrap(String id); // 更新admin_bootstrap记录。
  /**
   * 查询app_users、account_invitations、sys_user_roles记录。SQL 绑定条件或写入字段包含 email、role、offset。通过 SQL 限制结果数量或执行分页。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param offset 分页起始偏移量
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Map<String,Object>> users(@Param("email") String email, @Param("role") String role,
      @Param("offset") int offset); // 查询app_users、account_invitations、sys_user_roles记录。
  /**
   * 查询app_users、teacher_accounts、account_invitations记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Map<String,Object>> legacyUsers(); // 查询app_users、teacher_accounts、account_invitations记录。
  /**
   * 查询sys_roles记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Map<String,Object>> roleCatalog(); // 查询sys_roles记录。
  /**
   * 查询sys_permissions记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Map<String,Object>> permissionCatalog(); // 查询sys_permissions记录。
  /**
   * 更新sys_roles记录。SQL 绑定条件或写入字段包含 name、role。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int renameRole(@Param("role") String role, @Param("name") String name); // 更新sys_roles记录。
  /**
   * 更新sys_roles记录。角色权限变更后递增乐观锁版本。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   */
  void bumpRoleVersion(@Param("role") String role); // 递增角色乐观锁版本。
  /**
   * 删除sys_role_permissions记录。SQL 绑定条件或写入字段包含 role。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   */
  void clearPermissions(String role); // 删除sys_role_permissions记录。
  /**
   * 写入sys_role_permissions记录。SQL 绑定条件或写入字段包含 role、permission。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @param permission 需要绑定或检查的权限编码
   */
  void addPermission(@Param("role") String role, @Param("permission") String permission); // 写入sys_role_permissions记录。
  /**
   * 查询app_users、sys_user_roles、sys_role_permissions记录。
   *
   * @return SQL 条件匹配的记录数量或计数结果
   */
  int effectiveAdmins(); // 查询app_users、sys_user_roles、sys_role_permissions记录。
  /**
   * 查询account_invitations记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code Map<String, Object>}）；未匹配时的空值由调用方按业务处理
   */
  Map<String,Object> invitationByUser(String id); // 查询account_invitations记录。
  /**
   * 查询account_invitations记录。SQL 绑定条件或写入字段包含 email。
   *
   * @param email 待查询、注册、验证或变更的邮箱
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String invitationOwner(String email); // 查询account_invitations记录。
  /**
   * 查询account_invitations记录。SQL 绑定条件或写入字段包含 digest。
   *
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @return SQL 查询或写入的返回值（{@code Map<String, Object>}）；未匹配时的空值由调用方按业务处理
   */
  Map<String,Object> invitationByToken(String digest); // 查询account_invitations记录。
  /**
   * 查询account_invitations记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 digest。
   *
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @return SQL 查询或写入的返回值（{@code Map<String, Object>}）；未匹配时的空值由调用方按业务处理
   */
  Map<String,Object> lockInvitationByToken(String digest); // 查询account_invitations记录。
  /**
   * 删除account_invitations记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  void removeInvitation(String id); // 删除account_invitations记录。
  /**
   * 写入account_invitations记录。SQL 绑定条件或写入字段包含 id、email、digest、purpose、expires。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param email 待查询、注册、验证或变更的邮箱
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param expires 令牌、邀请或记录的到期时刻
   */
  void addInvitation(@Param("id") String id, @Param("email") String email,
      @Param("digest") String digest, @Param("purpose") String purpose, @Param("expires") java.sql.Timestamp expires); // 写入account_invitations记录。
  /**
   * 更新account_invitations记录。SQL 绑定条件或写入字段包含 status、digest。
   *
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int delivery(@Param("digest") String digest, @Param("status") String status); // 更新account_invitations记录。
  /**
   * 写入security_audit记录。SQL 绑定条件或写入字段包含 id、actor、action、target、before、after、reason、trace。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param actor 执行管理动作的用户 ID
   * @param action 记录到安全审计中的管理动作编码
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @param before 分页消息游标或变更前值
   * @param after 已读取事件游标或变更后值
   * @param reason 管理员操作原因或风险解释
   * @param trace 请求追踪标识，供日志和审计关联
   */
  void audit(@Param("id") String id, @Param("actor") String actor, @Param("action") String action,
      @Param("target") String target, @Param("before") String before, @Param("after") String after,
      @Param("reason") String reason, @Param("trace") String trace); // 写入security_audit记录。
  /**
   * IdentityMapper.auditList 分页查询这张表
   * 查询security_audit记录。SQL 绑定条件或写入字段包含 offset。通过 SQL 限制结果数量或执行分页。
   *
   * @param offset 分页起始偏移量
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Map<String,Object>> auditList(int offset); // 查询security_audit记录。
  /**
   * 查询managed_settings记录。SQL 绑定条件或写入字段包含 key。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String setting(String key); // 查询managed_settings记录。
  /**
   * 查询managed_settings记录的乐观锁版本。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 当前配置版本
   */
  int settingVersion(@Param("key") String key); // 查询管理配置的乐观锁版本。
  /**
   * 更新managed_settings记录。SQL 绑定条件或写入字段包含 value、key。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param value 待校验、转换或保存的值
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int updateSetting(@Param("key") String key, @Param("value") String value); // 更新managed_settings记录。
}
