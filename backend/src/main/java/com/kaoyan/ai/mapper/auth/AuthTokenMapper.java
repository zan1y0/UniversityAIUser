/**
 * 文件说明：认证令牌 MyBatis 接口，管理令牌会话、有效性检查、刷新轮换、活跃时间及撤销记录。
 */
package com.kaoyan.ai.mapper.auth;

import com.kaoyan.ai.model.auth.data.TokenSession;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 resources/mapper/auth/AuthTokenMapper.xml。
 * 认证令牌 MyBatis 接口，管理令牌会话、有效性检查、刷新轮换、活跃时间及撤销记录。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/auth/AuthTokenMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface AuthTokenMapper {
  /**
   * 查询auth_tokens记录。SQL 绑定条件或写入字段包含 id、user、now、cutoff。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param now 本次处理采用的当前时刻
   * @return SQL 条件匹配的记录数量或计数结果
   */
  default int countActive(String id, String user, java.sql.Timestamp now) { // 查询auth_tokens记录。
    return countActive(id, user, now, java.sql.Timestamp.from(now.toInstant().minusSeconds(1800)));
  }

  /**
   * 查询auth_tokens记录。SQL 绑定条件或写入字段包含 id、user、now、cutoff。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param now 本次处理采用的当前时刻
   * @param cutoff 查询或有效性判断的时间截点
   * @return SQL 条件匹配的记录数量或计数结果
   */
  int countActive(@Param("id") String id, @Param("user") String user, @Param("now") java.sql.Timestamp now,
      @Param("cutoff") java.sql.Timestamp cutoff); // 查询auth_tokens记录。
  /**
   * 更新auth_tokens记录。SQL 绑定条件或写入字段包含 now、id、user、cutoff。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param now 本次处理采用的当前时刻
   * @param cutoff 查询或有效性判断的时间截点
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int touch(@Param("id") String id, @Param("user") String user, @Param("now") java.sql.Timestamp now,
      @Param("cutoff") java.sql.Timestamp cutoff); // 更新auth_tokens记录。
  /**
   * 删除auth_tokens记录。SQL 绑定条件或写入字段包含 now。
   *
   * @param now 本次处理采用的当前时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int deleteExpired(@Param("now") java.sql.Timestamp now); // 删除auth_tokens记录。
  /**
   * 写入auth_tokens记录。SQL 绑定条件或写入字段包含 id、user、expires。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param expires 令牌、邀请或记录的到期时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insert(@Param("id") String id, @Param("user") String user, @Param("expires") java.sql.Timestamp expires); // 写入auth_tokens记录。
  /**
   * 删除auth_tokens记录。SQL 绑定条件或写入字段包含 id、user。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int delete(@Param("id") String id, @Param("user") String user); // 删除auth_tokens记录。
  /**
   * 写入auth_tokens记录。SQL 绑定条件或写入字段包含 row.tokenId、row.userId、expires、row.familyId、row.refreshHash、row.refreshExpiresAt、row.lastSeenAt、row.activeRole、row.authVersion。
   *
   * @param row 从数据库或输入读取的记录
   * @param expires 令牌、邀请或记录的到期时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insertSession(@Param("row") TokenSession row, @Param("expires") java.sql.Timestamp expires); // 写入auth_tokens记录。
  /**
   * 查询auth_tokens记录。SQL 绑定条件或写入字段包含 hash。
   *
   * @param hash 已计算的口令或令牌摘要
   * @return SQL 查询或写入的返回值（{@code TokenSession}）；未匹配时的空值由调用方按业务处理
   */
  TokenSession byRefresh(@Param("hash") String hash); // 查询auth_tokens记录。
  /**
   * 查询auth_tokens记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 hash。
   *
   * @param hash 已计算的口令或令牌摘要
   * @return SQL 查询或写入的返回值（{@code TokenSession}）；未匹配时的空值由调用方按业务处理
   */
  TokenSession lockRefresh(@Param("hash") String hash); // 查询auth_tokens记录。
  /**
   * 更新auth_tokens记录。SQL 绑定条件或写入字段包含 row.tokenId、expires、row.refreshHash、row.lastSeenAt、oldHash。
   *
   * @param row 从数据库或输入读取的记录
   * @param oldHash 轮换前的刷新凭证摘要
   * @param expires 令牌、邀请或记录的到期时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int rotate(@Param("row") TokenSession row, @Param("oldHash") String oldHash,
      @Param("expires") java.sql.Timestamp expires); // 更新auth_tokens记录。
  /**
   * 写入auth_refresh_history记录。SQL 绑定条件或写入字段包含 hash、family、expires。
   *
   * @param hash 已计算的口令或令牌摘要
   * @param family 刷新会话族标识
   * @param expires 令牌、邀请或记录的到期时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int remember(@Param("hash") String hash, @Param("family") String family,
      @Param("expires") java.sql.Timestamp expires); // 写入auth_refresh_history记录。
  /**
   * 查询auth_refresh_history记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 hash。
   *
   * @param hash 已计算的口令或令牌摘要
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String usedFamily(@Param("hash") String hash); // 查询auth_refresh_history记录。
  /**
   * 删除auth_tokens记录。SQL 绑定条件或写入字段包含 family。
   *
   * @param family 刷新会话族标识
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int revokeFamily(@Param("family") String family); // 删除auth_tokens记录。
  /**
   * 删除auth_refresh_history记录。SQL 绑定条件或写入字段包含 now。
   *
   * @param now 本次处理采用的当前时刻
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int deleteExpiredHistory(@Param("now") java.sql.Timestamp now); // 删除auth_refresh_history记录。
}
