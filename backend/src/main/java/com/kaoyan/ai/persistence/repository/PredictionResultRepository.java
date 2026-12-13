/**
 * 文件说明：模型预测结果审计仓储，记录实际返回内容、模型版本和缓存命中情况，支持区分请求与推理。
 */
package com.kaoyan.ai.persistence.repository;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 记录实际对外返回的数据；缓存命中单独标记，统计时可区分请求与推理次数。
 * 模型预测结果审计仓储，记录实际返回内容、模型版本和缓存命中情况，支持区分请求与推理。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code JdbcTemplate jdbc}。</p>
 */
@Repository
public class PredictionResultRepository {
  private final JdbcTemplate jdbc;

  /**
   * 创建PredictionResultRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param jdbc Spring JDBC 数据库访问组件
   */
  public PredictionResultRepository(JdbcTemplate jdbc) { // 初始化PredictionResultRepository，保存依赖或初始数据。
    this.jdbc = jdbc;
  }

  /**
   * 在当前事务中保存对应业务记录，保持调用方传入的用户和资源关联。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param subject 学习科目标识
   * @param operation 业务操作标识
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param latency 模型请求耗时
   * @param cacheHit 本次预测是否命中结果缓存
   * @param result 当前步骤返回的业务或模型结果
   */
  public void save(String user, String subject, String operation, String version,
      long latency, boolean cacheHit, JsonNode result) { // 在当前事务中保存对应业务记录，保持调用方传入的用户和资源关联。
    jdbc.update("INSERT INTO kt_prediction_results "
        + "(id,user_id,subject_id,operation_id,algorithm_version,latency_ms,cache_hit,result_json) "
        + "VALUES (?,?,?,?,?,?,?,?)", UUID.randomUUID().toString(), user, subject, operation,
        version, latency, cacheHit, result.toString());
  }
}
