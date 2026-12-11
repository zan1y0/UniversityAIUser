-- 每日学习统计：每个用户每个自然日一条记录，定时任务按 user_id + statistics_date 幂等写入。
-- scheduled_task_runs 用复合主键原子抢占“某天统计任务”，记录每次执行的状态与计数。
CREATE TABLE daily_learning_statistics (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id VARCHAR(36) NOT NULL,
  statistics_date DATE NOT NULL,
  study_minutes DECIMAL(12,4) NOT NULL DEFAULT 0,
  answered_count INT NOT NULL DEFAULT 0,
  correct_count INT NOT NULL DEFAULT 0,
  wrong_count INT NOT NULL DEFAULT 0,
  undetermined_count INT NOT NULL DEFAULT 0,
  accuracy_rate DECIMAL(5,2) NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  CONSTRAINT uk_daily_learning_statistics_user_date UNIQUE (user_id, statistics_date),
  CONSTRAINT fk_daily_learning_statistics_user FOREIGN KEY (user_id) REFERENCES app_users (id)
);
CREATE INDEX ix_daily_learning_statistics_date ON daily_learning_statistics (statistics_date);

CREATE TABLE scheduled_task_runs (
  task_name VARCHAR(64) NOT NULL,
  run_date DATE NOT NULL,
  status VARCHAR(16) NOT NULL,
  run_token VARCHAR(64) NOT NULL,
  started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  finished_at TIMESTAMP NULL,
  processed_users INT NOT NULL DEFAULT 0,
  succeeded_users INT NOT NULL DEFAULT 0,
  failed_users INT NOT NULL DEFAULT 0,
  failure_reason VARCHAR(500) NULL,
  PRIMARY KEY (task_name, run_date)
);
