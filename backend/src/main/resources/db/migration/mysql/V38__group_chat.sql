CREATE TABLE message_groups (
 id VARCHAR(36) PRIMARY KEY,
 name VARCHAR(60) NOT NULL,
 owner_id VARCHAR(36) NOT NULL,
 created_at VARCHAR(35) NOT NULL,
 FOREIGN KEY(owner_id) REFERENCES app_users(id)
);
CREATE INDEX ix_message_groups_owner ON message_groups(owner_id, created_at);
CREATE TABLE message_group_members (
 group_id VARCHAR(36) NOT NULL,
 user_id VARCHAR(36) NOT NULL,
 joined_at VARCHAR(35) NOT NULL,
 last_read_id BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(group_id, user_id),
 FOREIGN KEY(group_id) REFERENCES message_groups(id) ON DELETE CASCADE,
 FOREIGN KEY(user_id) REFERENCES app_users(id)
);
CREATE INDEX ix_message_group_members_user ON message_group_members(user_id, group_id);
CREATE TABLE message_group_messages (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 group_id VARCHAR(36) NOT NULL,
 sender_id VARCHAR(36) NOT NULL,
 client_id VARCHAR(36) NOT NULL,
 content VARCHAR(8192) NOT NULL,
 created_at VARCHAR(35) NOT NULL,
 UNIQUE(sender_id, client_id),
 FOREIGN KEY(group_id) REFERENCES message_groups(id) ON DELETE CASCADE,
 FOREIGN KEY(sender_id) REFERENCES app_users(id)
);
CREATE INDEX ix_message_group_messages_group ON message_group_messages(group_id, id);