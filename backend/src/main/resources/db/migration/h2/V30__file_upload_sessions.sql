-- 文件说明：分片上传会话表（H2 版本），与 MySQL 同名表保持一致的列与索引。
-- 结构沿用通用 JSON 聚合表约定（id / owner_id / version / payload），由 AggregateMapper 白名单访问。
CREATE TABLE upload_sessions (
 id VARCHAR(100) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1, payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_upload_sessions_owner ON upload_sessions(owner_id,created_at);