-- 本机库账号无 REFERENCES、INDEX 权限，外键与索引改在应用层与服务层保障，这里显式建普通索引。
ALTER TABLE teaching_publications ADD COLUMN assignment TEXT;

CREATE TABLE teaching_task_attachments (
  id VARCHAR(36) PRIMARY KEY,
  publication_id VARCHAR(36) NOT NULL,
  file_name VARCHAR(255) NOT NULL,
  content_type VARCHAR(120) NOT NULL,
  size_bytes INT NOT NULL,
  file_content LONGBLOB NOT NULL,
  INDEX ix_teaching_task_attachments_publication (publication_id)
);
