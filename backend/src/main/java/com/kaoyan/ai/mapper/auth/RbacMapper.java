/**
 * 文件说明：RBAC 关联查询与维护接口，查询用户角色和角色权限，并新增或撤销用户角色。
 */
package com.kaoyan.ai.mapper.auth;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * RBAC 关联查询与维护接口，查询用户角色和角色权限，并新增或撤销用户角色。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/auth/RbacMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface RbacMapper {
  /**
   * 查询sys_user_roles记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> roles(@Param("user") String user); // 查询sys_user_roles记录。
  /**
   * 查询sys_role_permissions记录。SQL 绑定条件或写入字段包含 role。
   *
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> permissions(@Param("role") String role); // 查询sys_role_permissions记录。
  /**
   * 写入sys_user_roles记录。SQL 绑定条件或写入字段包含 user、role。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int grant(@Param("user") String user, @Param("role") String role); // 写入sys_user_roles记录。
  /**
   * 删除sys_user_roles记录。SQL 绑定条件或写入字段包含 user、role。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int revoke(@Param("user") String user, @Param("role") String role); // 删除sys_user_roles记录。
}
