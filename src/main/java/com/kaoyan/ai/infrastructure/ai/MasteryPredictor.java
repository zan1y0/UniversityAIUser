package com.kaoyan.ai.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;

public interface MasteryPredictor {
  Optional<JsonNode> predict(JsonNode input);

  String version();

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
}
