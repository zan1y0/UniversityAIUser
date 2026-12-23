package com.kaoyan.ai.model.catalog.query;

/** 按考生参考分与院校参考线的分差划分择校梯度。 */
public record ScoreGapRange(Double minimumLineExclusive, double maximumLineInclusive) {
  public static ScoreGapRange of(double score, String difficulty) {
    return switch (difficulty == null ? "all" : difficulty) {
      case "hard" -> new ScoreGapRange(score - 10, score + 10);
      case "medium" -> new ScoreGapRange(score - 30, score - 10);
      case "easy" -> new ScoreGapRange(null, score - 30);
      default -> new ScoreGapRange(null, score + 10);
    };
  }

  public boolean matches(double line) {
    return line <= maximumLineInclusive && (minimumLineExclusive == null || line > minimumLineExclusive);
  }

  public static String tier(double score, double line) {
    if (line <= score - 30) return "easy";
    if (line <= score - 10) return "medium";
    return "hard";
  }
}
