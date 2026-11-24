package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.service.RuleMasteryPredictor;
import java.util.*;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 推理不可用时逐级回退：先试模型服务，失败则用规则统计口径。
 *
 * <p>说明：模型服务侧是有 LinUCB（线性上置信界）策略与 {@code POST /v1/bandit/feedback}
 * 协议的，学习过程也在服务内部完成、状态存在 {@code bandit_state.npz}。
 * 因此这里不需要在这里伪造 bandit 结果，但<b>需要把真实作答反馈回服务</b>，
 * 否则 A 矩阵与 b 向量永远停在初始值。反馈入口见 {@link #feedback}。
 */
@Primary
@Component
public class FallbackMasteryPredictor implements MasteryPredictor {
  private final HttpMasteryPredictor model;
  private final RuleMasteryPredictor rules;

  public FallbackMasteryPredictor(HttpMasteryPredictor model, RuleMasteryPredictor rules) {
    this.model = model;
    this.rules = rules;
  }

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

  /** 反馈只回传模型服务，规则实现没有学习能力，直接忽略。 */
  @Override
  public boolean feedback(String userId, String knowledgeId, double reward) {
    try {
      return model.feedback(userId, knowledgeId, reward);
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  @Override public String version() { return model.version(); }
  @Override public boolean enabled() { return model.enabled(); }
}
