/**
 * 文件说明：部分评分异常，在模型评分失败时携带已完成的客观题结果，供上层保留有效成绩。
 */
package com.kaoyan.ai.service.practice;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;

/**
 * 模型评分失败时保留已经完成的客观题成绩。
 * 部分评分异常，在模型评分失败时携带已完成的客观题结果，供上层保留有效成绩。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code ObjectNode partial}。</p>
 */
public class PartialScoringException extends ApiException {
  private final ObjectNode partial;

  /**
   * 创建PartialScoringException实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param partial 模型评分失败前已取得的部分有效成绩
   * @param cause 触发当前失败的底层异常
   */
  public PartialScoringException(ObjectNode partial, ApiException cause) { // 初始化PartialScoringException，保存依赖或初始数据。
    super(cause.status(), cause.code(), cause.getMessage());
    this.partial = partial;
  }

  /**
   * 返回评分异常中保留的已完成部分结果，供上层继续保存有效成绩。
   *
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode partial() { // 返回评分异常中保留的已完成部分结果，供上层继续保存有效成绩。
    return partial;
  }
}
