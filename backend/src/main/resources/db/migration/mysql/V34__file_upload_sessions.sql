-- 文件说明：分片上传会话表，记录一次大文件上传的总量、分片大小、用途与合并结果。
-- 结构沿用通用 JSON 聚合表约定（id / owner_id / version / payload），由 AggregateMapper 白名单访问。
-- 分片字节本身落在存储后端 uploads/<uploadId>/<index> 下，本表只保存会话状态。
-- 索引内联在建表语句里：运维账号只被授予 CREATE/ALTER，没有独立的 INDEX 权限。
CREATE TABLE upload_sessions (
 id VARCHAR(100) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1, payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY ix_upload_sessions_owner (owner_id, created_at)
);