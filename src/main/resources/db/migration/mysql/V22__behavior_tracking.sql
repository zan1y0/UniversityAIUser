CREATE TABLE behavior_events (
 id VARCHAR(100) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1, payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE behavior_events ADD INDEX ix_behavior_events_owner (owner_id,created_at);

CREATE TABLE behavior_features (
 id VARCHAR(100) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL,
 version INT NOT NULL DEFAULT 1, payload LONGTEXT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE behavior_features ADD INDEX ix_behavior_features_owner (owner_id,updated_at);
