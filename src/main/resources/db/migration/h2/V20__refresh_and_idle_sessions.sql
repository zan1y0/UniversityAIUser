ALTER TABLE auth_tokens ADD COLUMN family_id VARCHAR(36);
ALTER TABLE auth_tokens ADD COLUMN refresh_hash VARCHAR(64);
ALTER TABLE auth_tokens ADD COLUMN refresh_expires_at TIMESTAMP;
ALTER TABLE auth_tokens ADD COLUMN last_seen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE auth_tokens ADD COLUMN active_role VARCHAR(20);
ALTER TABLE auth_tokens ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX ix_auth_refresh_hash ON auth_tokens(refresh_hash);
CREATE INDEX ix_auth_family ON auth_tokens(family_id);
CREATE TABLE auth_refresh_history (
  token_hash VARCHAR(64) PRIMARY KEY,
  family_id VARCHAR(36) NOT NULL,
  expires_at TIMESTAMP NOT NULL
);
CREATE INDEX ix_refresh_history_expiry ON auth_refresh_history(expires_at);
