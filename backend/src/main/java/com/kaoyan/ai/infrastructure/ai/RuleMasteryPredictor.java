/**
 * 文件说明：规则掌握度预测器，按有效历史作答正确率汇总知识点证据，作为模型不可用时的预测来源。
 */
package com.kaoyan.ai.infrastructure.ai;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.infrastructure.ai.MasteryPredictor;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * 规则掌握度预测器，按有效历史作答正确率汇总知识点证据，作为模型不可用时的预测来源。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
@Component
public class RuleMasteryPredictor implements MasteryPredictor {
  public static final String VERSION = "empirical-correct-rate-v1";

  /**
   * 按历史作答汇总知识点正确率，输出规则来源、样本量和掌握度，不伪造模型方差或推荐题目。
   *
   * @param input 预测或择校规则的完整输入
   * @return 可选处理结果，不存在或实现不可用时返回空 Optional
   */
  @Override
  public Optional<JsonNode> predict(JsonNode input) { // 按历史作答汇总知识点正确率，输出规则来源、样本量和掌握度，不伪造模型方差或推荐题目。
    List<ObjectNode> sequence = new ArrayList<>();
    for (JsonNode row : input.path("history")) {
      JsonNode correct = row.path("correct");
      if (!correct.isIntegralNumber() || (correct.asInt() != 0 && correct.asInt() != 1)) continue;
      sequence.add(obj("knowledgeId", row.path("knowledgeId").asText("__unknown__"),
          "correct", correct.asInt() == 1));
    }
    var evidence = summarize(sequence);
    Set<String> ids = new TreeSet<>(evidence.keySet());
    input.path("candidates").forEach(id -> ids.add(id.asText()));
    var items = arr();
    for (String id : ids) {
      var observed = evidence.getOrDefault(id, new Evidence());
      items.add(obj("knowledgeId", id, "mastery", observed.mastery(), "sampleCount", observed.count(),
          "stddev", null, "weight", null, "source", "rule"));
    }
    return Optional.of(obj("modelVersion", VERSION, "knowledgeMastery", items,
        "recommendedQuestions", arr()));
  }

  /**
   * 返回当前经验正确率规则版本，供结果来源和审计识别。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  @Override public String version() { // 返回当前经验正确率规则版本，供结果来源和审计识别。
     return VERSION; }
  /**
   * 返回规则预测器可用状态，规则实现不依赖外部模型连接。
   *
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  @Override public boolean enabled() { // 返回规则预测器可用状态，规则实现不依赖外部模型连接。
     return true; }

  /**
   * 按知识点汇总有效布尔作答结果，生成样本数、正确数及近期证据。
   *
   * @param sequence 按顺序整理的训练证据
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public Map<String, Evidence> summarize(List<ObjectNode> sequence) { // 按知识点汇总有效布尔作答结果，生成样本数、正确数及近期证据。
    Map<String, Evidence> result = new HashMap<>();
    for (ObjectNode row : sequence) {
      if (!row.path("correct").isBoolean()) continue;
      result.computeIfAbsent(row.path("knowledgeId").asText(), key -> new Evidence())
          .record(row.path("correct").asBoolean());
    }
    return result;
  }

  /**
   * 知识点经验作答证据，累计样本数、正确数及近期窗口用于规则估计。
   */
  public static final class Evidence {
    private int count;
    private int correct;
    private final Deque<Boolean> recent = new ArrayDeque<>(5);

    /**
     * 将单次作答结果累加到知识点证据，更新总样本和近期样本窗口。
     *
     * @param answer 用户提交的答案
     */
    private void record(boolean answer) { // 将单次作答结果累加到知识点证据，更新总样本和近期样本窗口。
      count++;
      if (answer) correct++;
      if (recent.size() == 5) recent.removeFirst();
      recent.addLast(answer);
    }

    /**
     * 返回当前证据累计的有效作答样本数。
     *
     * @return 累计的有效作答样本数量
     */
    public int count() { // 返回当前证据累计的有效作答样本数。
       return count; }
    /**
     * 根据有效作答正确数和样本数计算经验掌握度，无样本时返回可空值。
     *
     * @return 有效正确数除以样本数得到的 0 到 1 比例；无样本时为 null
     */
    public Double mastery() { // 根据有效作答正确数和样本数计算经验掌握度，无样本时返回可空值。
       return count == 0 ? null : (double) correct / count; }
    /**
     * 返回近期作答窗口中的样本数。
     *
     * @return 近期作答窗口的样本数量
     */
    public int recentCount() { // 返回近期作答窗口中的样本数。
       return recent.size(); }
    /**
     * 返回近期作答窗口中的正确样本数。
     *
     * @return 近期作答窗口中正确样本的数量
     */
    public long recentCorrect() { // 返回近期作答窗口中的正确样本数。
       return recent.stream().filter(Boolean::booleanValue).count(); }
  }
}
