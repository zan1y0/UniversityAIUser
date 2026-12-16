package com.kaoyan.ai.service.analytics;

import com.kaoyan.ai.model.analytics.data.LearningStatisticsRun;
import com.kaoyan.ai.model.analytics.data.DailyLearningStatistics;
import java.time.LocalDate;

/**
 * LearningStatisticsService 的业务服务契约，实现位于 impl 包。
 */
public interface LearningStatisticsService {

  public static final String TASK_NAME = "daily_learning_statistics";

  LocalDate previousDay();

  LearningStatisticsRun run(LocalDate date);

  DailyLearningStatistics calculate(String userId, LocalDate date);

}
