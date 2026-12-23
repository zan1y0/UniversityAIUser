package com.kaoyan.ai.model.catalog.query;

/** 院校目录数据库筛选条件，count 和 page 共享同一组参数。 */
public record ProgramFilterQuery(int year, String major, String region, String difficulty,
    Double score, String school, long offset, int limit, boolean schoolExact, ScoreGapRange scoreGapRange) {
  public ProgramFilterQuery(int year, String major, String region, String difficulty,
      Double score, String school, long offset, int limit, boolean schoolExact) {
    this(year, major, region, difficulty, score, school, offset, limit, schoolExact, null);
  }
  public ProgramFilterQuery(int year, String major, String region, String difficulty,
      Double score, String school, long offset, int limit) {
    this(year, major, region, difficulty, score, school, offset, limit, false);
  }
}
