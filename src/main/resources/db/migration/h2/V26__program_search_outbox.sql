-- 院校专业全文检索增量同步：H2 本地库只建事件表与状态表。
-- H2 与 MySQL 的触发器语法不兼容，本地/测试模式通过显式重建索引验证检索；
-- MySQL 生产迁移 V29 负责在 programs 写入时生成 outbox 事件。
CREATE TABLE program_search_outbox (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  program_id VARCHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_error VARCHAR(500),
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_program_search_outbox_pending
  ON program_search_outbox (status, next_attempt_at, id);

CREATE TABLE program_search_sync_state (
  id INT PRIMARY KEY,
  maintenance INT NOT NULL DEFAULT 0
);
INSERT INTO program_search_sync_state (id, maintenance) VALUES (1, 0);
