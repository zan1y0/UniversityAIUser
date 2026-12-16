/**
 * 文件说明：幂等记录 MyBatis 接口，查询、保存和删除用户操作对应的请求指纹及响应结果。
 */
package com.kaoyan.ai.mapper.idempotency;

import com.kaoyan.ai.model.idempotency.data.IdempotencyEntry;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 resources/mapper/idempotency/IdempotencyMapper.xml。
 * 幂等记录 MyBatis 接口，查询、保存和删除用户操作对应的请求指纹及响应结果。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/idempotency/IdempotencyMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface IdempotencyMapper {

  /**
   * 查询idempotency_records记录。SQL 绑定条件或写入字段包含 user、operation、key。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return SQL 查询或写入的返回值（{@code IdempotencyEntry}）；未匹配时的空值由调用方按业务处理
   */
  IdempotencyEntry find(@Param("user") String user, @Param("operation") String operation, @Param("key") String key); // 查询idempotency_records记录。
  /**
   * 写入idempotency_records记录。SQL 绑定条件或写入字段包含 user、operation、key、fingerprint、status、response。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param fingerprint 规范化请求或输入内容的摘要
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param response 当前 HTTP 响应，用于返回状态、响应头或认证 Cookie
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insert(@Param("user") String user, @Param("operation") String operation, @Param("key") String key,
      @Param("fingerprint") String fingerprint, @Param("status") int status, @Param("response") String response); // 写入idempotency_records记录。
  /**
   * 删除idempotency_records记录。SQL 绑定条件或写入字段包含 user、operation、key。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int delete(@Param("user") String user, @Param("operation") String operation, @Param("key") String key); // 删除idempotency_records记录。
}
