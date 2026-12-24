/**
 * 文件说明：面试总结总评兜底生成，模型未返回 summary 时根据维度评分给出可读总结。
 */
package com.kaoyan.ai.service.interview;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 面试报告总评辅助工具。
 * <p>模型偶尔只返回维度评分而将 summary 置空；这里基于已有维度分数生成不虚构事实的总评，
 * 避免前端在“面试总结”区域展示“未生成文字说明”这类断尾文案。</p>
 */
public final class InterviewSummaries {
  private InterviewSummaries() {}

  /**
   * 为已完成的报告补齐 summary；未完成或已有总评的报告原样返回。
   *
   * @param stored 已持久化的面试报告
   * @return 带总评的报告
   */
  public static JsonNode withSummary(ObjectNode stored) {
    if (!"completed".equals(stored.path("status").asText())) return stored;
    String summary = stored.path("summary").asText("");
    if (!summary.isBlank()) return stored;
    ObjectNode copy = stored.deepCopy();
    copy.put("summary", derive(copy.path("dimensions")));
    return copy;
  }

  /**
   * 根据各维度得分生成本次面试总评。
   *
   * @param dimensions 面试报告中的维度评分数组
   * @return 非空的中文总评
   */
  // 【答辩】报告兜底：模型 summary 为空时，按 dimensions 拼 2～3 句中文总评，保证报告一定有总结文字。
  public static String derive(JsonNode dimensions) {
    List<JsonNode> valid = new ArrayList<>();
    double totalScore = 0;
    double totalMax = 0;
    for (JsonNode dimension : dimensions) {
      double maxScore = dimension.path("maxScore").asDouble(0);
      if (maxScore <= 0) continue;
      double score = Math.max(0, Math.min(maxScore, dimension.path("score").asDouble(0)));
      valid.add(dimension);
      totalScore += score;
      totalMax += maxScore;
    }
    if (valid.isEmpty()) {
      return "本次复试已完成，暂无可汇总的维度评分，请结合回答记录进行复盘。";
    }
    int averagePercent = (int) Math.round(totalScore / totalMax * 100);
    valid.sort(Comparator.comparingDouble(
        item -> item.path("score").asDouble(0) / item.path("maxScore").asDouble(1)));
    JsonNode weakest = valid.get(0);
    JsonNode strongest = valid.get(valid.size() - 1);
    String bestName = strongest.path("name").asText("");
    String weakName = weakest.path("name").asText("");
    StringBuilder summary = new StringBuilder("本次复试各维度平均得分约 ")
        .append(averagePercent)
        .append("%。");
    if (valid.size() > 1 && !bestName.equals(weakName)) {
      summary.append("其中「")
          .append(bestName)
          .append("」表现相对较好，「")
          .append(weakName)
          .append("」还有较大提升空间。");
    } else {
      int percent = (int) Math.round(
          strongest.path("score").asDouble(0) / strongest.path("maxScore").asDouble(1) * 100);
      summary.append("其中「").append(bestName).append("」得分率约 ").append(percent).append("%。");
    }
    summary.append("建议结合下方各维度反馈，补充具体项目细节、技术栈与个人贡献，并按“背景—任务—行动—结果”组织回答。");
    return summary.toString();
  }
}