/**
 * 文件说明：幂等结果仓储，在业务事务内保存和查询请求指纹及响应，避免重复执行同一操作。
 */
package com.kaoyan.ai.repository.idempotency;

import com.kaoyan.ai.model.idempotency.data.IdempotencyEntry;
import com.kaoyan.ai.mapper.idempotency.IdempotencyMapper;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * 幂等响应与业务数据由同一 Spring 事务提交。
 * 幂等结果仓储，在业务事务内保存和查询请求指纹及响应，避免重复执行同一操作。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code IdempotencyMapper mapper}。</p>
 */
@Repository
public class IdempotencyRepository {
  private final IdempotencyMapper mapper;

  /**
   * 创建IdempotencyRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   */
  public IdempotencyRepository(IdempotencyMapper mapper) { // 初始化IdempotencyRepository，保存依赖或初始数据。
    this.mapper = mapper;
  }

  /**
   * 按本仓储约定的用户、资源或业务键查询记录，不存在时返回可选空结果。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  public Optional<IdempotencyEntry> find(String user, String operation, String key) { // 按本仓储约定的用户、资源或业务键查询记录，不存在时返回可选空结果。
    return Optional.ofNullable(mapper.find(user, operation, key));
  }

  /**
   * 在当前事务中保存对应业务记录，保持调用方传入的用户和资源关联。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param fingerprint 规范化请求或输入内容的摘要
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param response 当前 HTTP 响应，用于返回状态、响应头或认证 Cookie
   */
  public void save(
      String user, String operation, String key, String fingerprint, int status, String response) { // 在当前事务中保存对应业务记录，保持调用方传入的用户和资源关联。
    mapper.insert(user, operation, key, fingerprint, status, response);
  }

  /**
   * 按用户和业务键删除对应记录，具体 SQL 与归属限制由对应 Mapper 执行。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param operation 业务操作标识
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   */
  public void delete(String user, String operation, String key) { // 按用户和业务键删除对应记录，具体 SQL 与归属限制由对应 Mapper 执行。
    mapper.delete(user, operation, key);
  }
}
