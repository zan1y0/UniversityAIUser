-- 院校专业全文检索增量同步。
-- programs 是 JSON 快照表，业务写入发生在事务内；触发器只登记 program_id，
-- 消费者处理时重新读取数据库当前公开状态，因此旧事件不会把旧内容写回索引。
CREATE TABLE program_search_outbox (
  id BIGINT NOT NULL AUTO_INCREMENT,
  program_id VARCHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  last_error VARCHAR(500) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY ix_program_search_outbox_pending (status, next_attempt_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE program_search_sync_state (
  id INT NOT NULL,
  maintenance INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO program_search_sync_state (id, maintenance) VALUES (1, 0);

-- 单语句触发器体，避免依赖 DELIMITER 解析；同一 program 已有待处理事件时不重复登记。
CREATE TRIGGER trg_program_search_outbox_insert
AFTER INSERT ON programs FOR EACH ROW
INSERT INTO program_search_outbox (program_id)
SELECT NEW.id
WHERE NEW.owner_id = 'public'
  AND NOT EXISTS (
    SELECT 1 FROM program_search_outbox o
    WHERE o.program_id = NEW.id AND o.status = 'PENDING'
  );

CREATE TRIGGER trg_program_search_outbox_update
AFTER UPDATE ON programs FOR EACH ROW
INSERT INTO program_search_outbox (program_id)
SELECT NEW.id
WHERE (OLD.owner_id = 'public' OR NEW.owner_id = 'public')
  AND NOT EXISTS (
    SELECT 1 FROM program_search_outbox o
    WHERE o.program_id = NEW.id AND o.status = 'PENDING'
  );

CREATE TRIGGER trg_program_search_outbox_delete
AFTER DELETE ON programs FOR EACH ROW
INSERT INTO program_search_outbox (program_id)
SELECT OLD.id
WHERE OLD.owner_id = 'public'
  AND NOT EXISTS (
    SELECT 1 FROM program_search_outbox o
    WHERE o.program_id = OLD.id AND o.status = 'PENDING'
  );
