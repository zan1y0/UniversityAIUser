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
   * 把学生实际作答回传给模型服务的 LinUCB（线性上置信界）在线学习。
   *
   * <p>reward 口径必须与训练侧一致：掌握度增益 {@code g(m)=0.03·m·(1−m)}，顶点在 m=0.5。
   * 若改用"答对=1 / 答错=0"，LinUCB 会退化成偏好简单题，与阶段 7 的实测结论矛盾
   * （贪心选最低掌握度时答对率仅 5.9%，增益反而最低）。
   *
   * <p>默认不支持（规则实现不需要学习），因此这里给默认方法而不是抽象方法。
   *
   * @return {@code true} 表示模型服务确认收到并已更新
   */
  default boolean feedback(String userId, String knowledgeId, double reward) {
    return false;
  }

  /**
   * 返回最近一次预测失败的原因，供上层日志区分降级来源；规则实现和预测成功时为空。
   *
   * @return 降级原因标识；没有失败或实现不区分原因时为 null
   */
  default String lastFallbackReason() { return null; }
}
