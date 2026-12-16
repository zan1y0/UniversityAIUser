/**
 * 文件说明：动态聚合表名值对象，通过白名单限制 SQL 可访问的表名，避免任意表名拼接。
 */
package com.kaoyan.ai.model.record.query;

import java.util.Set;

/**
 * 表名不可使用预编译参数，通过不可变白名单类型保证 Mapper 动态表名安全。
 * 动态聚合表名值对象，通过白名单限制 SQL 可访问的表名，避免任意表名拼接。
 * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
 *
 * @param name 当前操作使用的字段名、模型名或展示名称
 */
public record AggregateTable(String name) {
  public static final Set<String> NAMES = Set.of(
          "profiles",
          "avatar_preferences",
          "avatar_interactions",
          "reminder_preferences",
          "study_supervision",
          "checkins",
          "programs",
          "knowledge_trees",
          "subjects",
          "books",
          "questions",
          "papers",
          "evaluations",
          "conversations",
          "qa_messages",
          "recognitions",
          "practice_sessions",
          "attempts",
          "wrong_items",
          "plans",
          "exam_sessions",
          "exam_submissions",
          "exam_results",
          "score_snapshots",
          "interviews",
          "interview_turns",
          "interview_reports",
          "study_events",
          "behavior_events",
          "behavior_features",
          "notices",
          "notice_revisions",
          "news_follows",
          "milestones",
          "notifications",
          "jobs",
          "files",
          "job_commands",
          "recommendation_state",
          "recommendation_batches",
          "question_preferences",
          "upload_sessions");

  /**
   * 创建AggregateTable实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   */
  public AggregateTable { // 初始化AggregateTable，保存依赖或初始数据。
    if (!NAMES.contains(name)) throw new IllegalArgumentException("未知聚合表");
  }
}
