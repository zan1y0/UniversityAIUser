/**
 * 文件说明：知识掌握度预测接口，统一模型和规则实现的预测输入、结果及版本信息。
 */
package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;

/**
 * 知识掌握度预测接口，统一模型和规则实现的预测输入、结果及版本信息。
 */
public interface MasteryPredictor {
  /**
   * 依据约定输入返回可选掌握度预测；实现不可用时返回空结果，由调用方选择规则降级。
   *
   * @param input 预测或择校规则的完整输入
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  Optional<JsonNode> predict(JsonNode input);
  /**
   * 提供实现的模型或规则版本，用于结果来源追踪。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  String version();
  /**
   * 说明实现当前是否启用或具备可调用条件。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  boolean enabled();
  /**
   * 返回最近一次预测失败的原因，供上层日志区分降级来源；规则实现和预测成功时为空。
   *
   * @return 降级原因标识；没有失败或实现不区分原因时为 null
   */
  default String lastFallbackReason() { return null; }
}
