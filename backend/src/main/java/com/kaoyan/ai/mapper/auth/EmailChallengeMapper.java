/**
 * 文件说明：邮箱验证码 MyBatis 接口，管理验证挑战、有效期、尝试次数与发送限制相关数据。
 */
package com.kaoyan.ai.mapper.auth;

import java.sql.Timestamp;
import org.apache.ibatis.annotations.Param;

/**
 * 邮箱验证码 MyBatis 接口，管理验证挑战、有效期、尝试次数与发送限制相关数据。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/auth/EmailChallengeMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface EmailChallengeMapper {
  /**
   * 邮箱验证挑战记录，承载摘要、有效期及验证尝试相关信息。
   * <p>持久化实现：SQL 直接定义在接口方法的 MyBatis 注解中。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @param expires 令牌、邀请或记录的到期时刻
   * @param failures 调用方传入的 {@code failures}（类型 {@code int}），参与本方法说明的处理流程
   */
  record Challenge(String digest, Timestamp expires, int failures) {}
  /**
   * 查询email_challenges记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   * @return SQL 查询或写入的返回值（{@code Challenge}）；未匹配时的空值由调用方按业务处理
   */
  Challenge find(@Param("purpose") String purpose, @Param("email") String email, @Param("scope") String scope); // 查询email_challenges记录。
  /**
   * 删除email_challenges记录。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   */
  void remove(@Param("purpose") String purpose, @Param("email") String email, @Param("scope") String scope); // 删除email_challenges记录。
  /**
   * 写入email_challenges记录。SQL 绑定条件或写入字段包含 purpose、email、scope、digest、expires。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   * @param digest 已计算的凭证摘要，用于数据库匹配
   * @param expires 令牌、邀请或记录的到期时刻
   */
  void add(@Param("purpose") String purpose, @Param("email") String email, @Param("scope") String scope,
      @Param("digest") String digest, @Param("expires") Timestamp expires); // 写入email_challenges记录。
  /**
   * 更新email_challenges记录。
   *
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param email 待查询、注册、验证或变更的邮箱
   * @param scope 验证挑战的作用域
   */
  void fail(@Param("purpose") String purpose, @Param("email") String email, @Param("scope") String scope); // 更新email_challenges记录。
  /**
   * 查询email_send_quota记录。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param period 统计或时间窗口范围
   * @param start 时间区间起点或分页起始位置
   * @return SQL 条件匹配的记录数量或计数结果
   */
  Integer count(@Param("key") String key, @Param("period") int period, @Param("start") long start); // 查询email_send_quota记录。
  /**
   * 写入email_send_quota记录。SQL 绑定条件或写入字段包含 key、period、start。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param period 统计或时间窗口范围
   * @param start 时间区间起点或分页起始位置
   */
  void createBucket(@Param("key") String key, @Param("period") int period, @Param("start") long start); // 写入email_send_quota记录。
  /**
   * 更新email_send_quota记录。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param period 统计或时间窗口范围
   * @param start 时间区间起点或分页起始位置
   */
  void increment(@Param("key") String key, @Param("period") int period, @Param("start") long start); // 更新email_send_quota记录。
  /**
   * 更新email_send_quota记录。SQL 绑定条件或写入字段包含 value。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param period 统计或时间窗口范围
   * @param start 时间区间起点或分页起始位置
   * @param value 待校验、转换或保存的值
   */
  void setCount(@Param("key") String key, @Param("period") int period, @Param("start") long start,
      @Param("value") int value); // 更新email_send_quota记录。
  /**
   * 删除email_send_quota记录。SQL 绑定条件或写入字段包含 cutoff。
   *
   * @param cutoff 查询或有效性判断的时间截点
   */
  void cleanQuota(long cutoff); // 删除email_send_quota记录。
  /**
   * 删除email_challenges记录。SQL 绑定条件或写入字段包含 cutoff。
   *
   * @param cutoff 查询或有效性判断的时间截点
   */
  void cleanChallenges(Timestamp cutoff); // 删除email_challenges记录。
}
