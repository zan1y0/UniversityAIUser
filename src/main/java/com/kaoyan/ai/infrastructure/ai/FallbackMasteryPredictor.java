/**
 * 文件说明：知识掌握度预测降级适配器，优先调用 HTTP 模型，模型不可用时使用规则预测器。
 */
package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.infrastructure.ai.RuleMasteryPredictor;
import java.util.*;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 知识掌握度预测降级适配器，优先调用 HTTP 模型，模型不可用时使用规则预测器。
 *
 * <p>推理不可用时逐级回退：先试模型服务，失败则用规则统计口径，不伪造 bandit 结果。
 * 模型服务侧通过 {@code POST /v1/bandit/feedback} 协议完成 LinUCB（线性上置信界）
 * 在线学习，真实作答经 {@link #feedback} 回传，避免 A 矩阵与 b 向量停在初始值。
 *
 * <p>主要协作依赖：{@code HttpMasteryPredictor model}；{@code RuleMasteryPredictor rules}。</p>
 */
@Primary
@Component
public class FallbackMasteryPredictor implements MasteryPredictor {
  private final HttpMasteryPredictor model;
  private final RuleMasteryPredictor rules;

  /**
   * 创建FallbackMasteryPredictor实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param model 模型调用组件或模型输出约束
   * @param rules 规则掌握度预测器
   */
  public FallbackMasteryPredictor(HttpMasteryPredictor model, RuleMasteryPredictor rules) {
    this.model = model;
    this.rules = rules;
  }

  /**
   * 优先请求 HTTP 模型，模型返回空或抛出运行异常时调用规则预测器，保持上层流程可继续。
   *
   * @param input 预测或择校规则的完整输入
   * @return 可选处理结果，不存在或不可用时返回空 Optional
   */
  @Override
  public Optional<JsonNode> predict(JsonNode input) {
    try {
      Optional<JsonNode> result = model.predict(input);
      if (result.isPresent()) return result;
    } catch (RuntimeException ignored) {
      // 上层不会因推理服务异常而中断。贪心推荐在业务层有有效估计时执行。
    }
    return rules.predict(input);
  }

  /**
   * 反馈只回传模型服务，规则实现没有学习能力，直接忽略。
   *
   * @return 模型服务确认收到并更新返回 true，异常时返回 false
   */
  @Override
  public boolean feedback(String userId, String knowledgeId, double reward) {
    try {
      return model.feedback(userId, knowledgeId, reward);
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  /**
   * 读取 HTTP 模型适配器公布的版本信息，供调用链识别配置版本。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override public String version() { return model.version(); }

  /**
   * 读取外部模型启用状态，供上层判断是否配置模型预测能力。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  @Override public boolean enabled() { return model.enabled(); }
  /**
   * 透传 HTTP 模型的降级原因，使上层日志仍能区分未启用、版本不匹配、超时和响应不合法。
   *
   * @return 降级原因标识；本次模型调用成功时为 null
   */
  @Override public String lastFallbackReason() { return model.lastFallbackReason(); }
}
