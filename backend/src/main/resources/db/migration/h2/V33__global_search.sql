-- 搜索独立投影、事务 Outbox 和重建写入屏障。迁移不访问 ES，不重建/删除任何索引。
CREATE TABLE global_search_schools (
 id VARCHAR(64) PRIMARY KEY, school_name VARCHAR(512) NOT NULL
);
CREATE TABLE global_search_state (
 id INT PRIMARY KEY, maintenance INT NOT NULL DEFAULT 0, generation BIGINT NOT NULL DEFAULT 0
);
INSERT INTO global_search_state(id,maintenance,generation) VALUES(1,0,0);
ALTER TABLE program_search_sync_state ADD COLUMN generation BIGINT NOT NULL DEFAULT 0;
CREATE TABLE global_search_outbox (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, source_table VARCHAR(32) NOT NULL, biz_id VARCHAR(160) NOT NULL,
 old_school VARCHAR(512), status VARCHAR(16) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
 next_attempt_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), last_error VARCHAR(500),
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
CREATE INDEX ix_global_search_pending ON global_search_outbox(status,next_attempt_at,id);
CREATE TRIGGER trg_global_search_programs_insert
AFTER INSERT ON programs FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_programs_update
AFTER UPDATE ON programs FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_programs_delete
AFTER DELETE ON programs FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_questions_insert
AFTER INSERT ON questions FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_questions_update
AFTER UPDATE ON questions FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_questions_delete
AFTER DELETE ON questions FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_subjects_insert
AFTER INSERT ON subjects FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_subjects_update
AFTER UPDATE ON subjects FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_subjects_delete
AFTER DELETE ON subjects FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_knowledge_trees_insert
AFTER INSERT ON knowledge_trees FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_knowledge_trees_update
AFTER UPDATE ON knowledge_trees FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_knowledge_trees_delete
AFTER DELETE ON knowledge_trees FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_notices_insert
AFTER INSERT ON notices FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_notices_update
AFTER UPDATE ON notices FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_notices_delete
AFTER DELETE ON notices FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_program_catalog_archive_insert
AFTER INSERT ON program_catalog_archive FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_program_catalog_archive_update
AFTER UPDATE ON program_catalog_archive FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
CREATE TRIGGER trg_global_search_program_catalog_archive_delete
AFTER DELETE ON program_catalog_archive FOR EACH ROW CALL "com.kaoyan.ai.infrastructure.search.SearchOutboxTrigger";
