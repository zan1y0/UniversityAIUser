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
DROP TRIGGER IF EXISTS trg_program_search_outbox_insert;
DROP TRIGGER IF EXISTS trg_program_search_outbox_update;
DROP TRIGGER IF EXISTS trg_program_search_outbox_delete;
CREATE TRIGGER trg_global_search_programs_insert
AFTER INSERT ON programs FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(NEW.id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_programs_update
AFTER UPDATE ON programs FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(NEW.id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',NEW.id,JSON_UNQUOTE(JSON_EXTRACT(OLD.payload,'$.schoolName')));
END;
CREATE TRIGGER trg_global_search_programs_delete
AFTER DELETE ON programs FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(OLD.id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',OLD.id,JSON_UNQUOTE(JSON_EXTRACT(OLD.payload,'$.schoolName')));
END;
CREATE TRIGGER trg_global_search_questions_insert
AFTER INSERT ON questions FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('questions',NEW.id,NULL);
END;
/*数据库发生变化，触发器自动记录事件*/
CREATE TRIGGER trg_global_search_questions_update
AFTER UPDATE ON questions FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('questions',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_questions_delete
AFTER DELETE ON questions FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('questions',OLD.id,NULL);
END;
CREATE TRIGGER trg_global_search_subjects_insert
AFTER INSERT ON subjects FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('subjects',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_subjects_update
AFTER UPDATE ON subjects FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('subjects',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_subjects_delete
AFTER DELETE ON subjects FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('subjects',OLD.id,NULL);
END;
CREATE TRIGGER trg_global_search_knowledge_trees_insert
AFTER INSERT ON knowledge_trees FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('knowledge_trees',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_knowledge_trees_update
AFTER UPDATE ON knowledge_trees FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('knowledge_trees',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_knowledge_trees_delete
AFTER DELETE ON knowledge_trees FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('knowledge_trees',OLD.id,NULL);
END;
CREATE TRIGGER trg_global_search_notices_insert
AFTER INSERT ON notices FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('notices',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_notices_update
AFTER UPDATE ON notices FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('notices',NEW.id,NULL);
END;
CREATE TRIGGER trg_global_search_notices_delete
AFTER DELETE ON notices FOR EACH ROW
BEGIN
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('notices',OLD.id,NULL);
END;
CREATE TRIGGER trg_global_search_program_catalog_archive_insert
AFTER INSERT ON program_catalog_archive FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(NEW.program_id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',NEW.program_id,NULL);
END;
CREATE TRIGGER trg_global_search_program_catalog_archive_update
AFTER UPDATE ON program_catalog_archive FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(NEW.program_id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',NEW.program_id,NULL);
END;
CREATE TRIGGER trg_global_search_program_catalog_archive_delete
AFTER DELETE ON program_catalog_archive FOR EACH ROW
BEGIN
UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1;
INSERT INTO program_search_outbox(program_id) VALUES(OLD.program_id);
UPDATE global_search_state SET generation=generation+1 WHERE id=1;
INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES('programs',OLD.program_id,NULL);
END;
