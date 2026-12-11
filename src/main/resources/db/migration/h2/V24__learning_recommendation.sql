-- 实时练习题推荐：Flink 计算结果、推荐投放记录、答题事件待投递箱。
CREATE TABLE IF NOT EXISTS recommendation_state (
 id VARCHAR(100) PRIMARY KEY,
 owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1,
 payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ix_recommendation_state_owner ON recommendation_state(owner_id, updated_at);

CREATE TABLE IF NOT EXISTS recommendation_batches (
 id VARCHAR(100) PRIMARY KEY,
 owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1,
 payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ix_recommendation_batches_owner ON recommendation_batches(owner_id, created_at);

-- 与答题记录同事务写入；Kafka 离线时由后台任务重试补发。
CREATE TABLE IF NOT EXISTS learning_outbox (
 id VARCHAR(100) PRIMARY KEY,
 owner_id VARCHAR(36) NOT NULL,
 event_type VARCHAR(40) NOT NULL,
 payload LONGTEXT NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 attempts INT NOT NULL DEFAULT 0,
 next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 last_error VARCHAR(500),
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 sent_at TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ix_learning_outbox_pending ON learning_outbox(status, next_attempt_at);
