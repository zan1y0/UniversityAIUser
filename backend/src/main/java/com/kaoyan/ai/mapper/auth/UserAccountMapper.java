/**
 * 文件说明：兼容账号 MyBatis 接口，按登录名或用户标识查询账号并提供账号创建等持久化操作。
 */
package com.kaoyan.ai.mapper.auth;

import com.kaoyan.ai.model.auth.data.UserAccount;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 resources/mapper/auth/UserAccountMapper.xml。
 * 兼容账号 MyBatis 接口，按登录名或用户标识查询账号并提供账号创建等持久化操作。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/auth/UserAccountMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface UserAccountMapper {

  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 loginName。
   *
   * @param loginName 账号登录名
   * @return SQL 查询或写入的返回值（{@code UserAccount}）；未匹配时的空值由调用方按业务处理
   */
  UserAccount findByLoginName(@Param("loginName") String loginName); // 查询app_users记录。
  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code UserAccount}）；未匹配时的空值由调用方按业务处理
   */
  UserAccount findById(@Param("id") String id); // 查询app_users记录。
  /**
   * 查询teacher_accounts、app_users记录。SQL 绑定条件或写入字段包含 loginName。
   *
   * @param loginName 账号登录名
   * @return SQL 查询或写入的返回值（{@code UserAccount}）；未匹配时的空值由调用方按业务处理
   */
  UserAccount findTeacherByLoginName(@Param("loginName") String loginName); // 查询teacher_accounts、app_users记录。
  /**
   * 查询teacher_accounts、app_users记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code UserAccount}）；未匹配时的空值由调用方按业务处理
   */
  UserAccount findTeacherById(@Param("id") String id); // 查询teacher_accounts、app_users记录。
  /**
   * 写入teacher_accounts记录。SQL 绑定条件或写入字段包含 id、loginName、passwordHash。
   *
   * @param account 从数据库读取的账号记录
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insertTeacherCredentials(UserAccount account); // 写入teacher_accounts记录。
  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 条件匹配的记录数量或计数结果
   */
  int countById(@Param("id") String id); // 查询app_users记录。
  /**
   * 写入app_users记录。SQL 绑定条件或写入字段包含 id、loginName、displayName、passwordHash。
   *
   * @param account 从数据库读取的账号记录
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insert(UserAccount account); // 写入app_users记录。
  /**
   * 查询app_users记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String lockById(@Param("id") String id); // 查询app_users记录。
  /**
   * 查询app_users记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> findAllIds(); // 查询app_users记录。
}
