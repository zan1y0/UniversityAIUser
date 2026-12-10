CREATE TABLE question_preferences (
 id VARCHAR(100) PRIMARY KEY,
 owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1,
 payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_question_preferences_owner ON question_preferences(owner_id);
