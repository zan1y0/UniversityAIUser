-- 补齐 MySQL V24 已有的教学任务内容与附件；不改写已应用迁移。
ALTER TABLE teaching_publications ADD COLUMN assignment TEXT;

CREATE TABLE teaching_task_attachments (
  id VARCHAR(36) PRIMARY KEY,
  publication_id VARCHAR(36) NOT NULL,
  file_name VARCHAR(255) NOT NULL,
  content_type VARCHAR(120) NOT NULL,
  size_bytes INT NOT NULL,
  file_content BLOB NOT NULL,
  FOREIGN KEY (publication_id) REFERENCES teaching_publications(id)
);
CREATE INDEX ix_teaching_task_attachments_publication
  ON teaching_task_attachments(publication_id);
