CREATE TABLE message_friend_requests (
 id VARCHAR(36) PRIMARY KEY,
 user_low VARCHAR(36) NOT NULL, user_high VARCHAR(36) NOT NULL,
 sender_id VARCHAR(36) NOT NULL, recipient_id VARCHAR(36) NOT NULL,
 greeting VARCHAR(200) NOT NULL, status VARCHAR(16) NOT NULL, updated_at VARCHAR(35) NOT NULL,
 UNIQUE(user_low,user_high), CHECK(user_low < user_high),
 CHECK(status IN ('pending','accepted','rejected')),
 FOREIGN KEY(user_low) REFERENCES app_users(id), FOREIGN KEY(user_high) REFERENCES app_users(id),
 FOREIGN KEY(sender_id) REFERENCES app_users(id), FOREIGN KEY(recipient_id) REFERENCES app_users(id)
);
CREATE INDEX ix_message_requests_recipient ON message_friend_requests(recipient_id,status);
CREATE INDEX ix_message_requests_sender ON message_friend_requests(sender_id,updated_at);
CREATE TABLE message_friendships (
 user_low VARCHAR(36) NOT NULL, user_high VARCHAR(36) NOT NULL, created_at VARCHAR(35) NOT NULL,
 PRIMARY KEY(user_low,user_high), CHECK(user_low < user_high),
 FOREIGN KEY(user_low) REFERENCES app_users(id), FOREIGN KEY(user_high) REFERENCES app_users(id)
);
CREATE TABLE message_chat_records (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, sender_id VARCHAR(36) NOT NULL, recipient_id VARCHAR(36) NOT NULL,
 client_id VARCHAR(36) NOT NULL, content VARCHAR(2000) NOT NULL, created_at VARCHAR(35) NOT NULL,
 UNIQUE(sender_id,client_id), CHECK(sender_id <> recipient_id),
 FOREIGN KEY(sender_id) REFERENCES app_users(id), FOREIGN KEY(recipient_id) REFERENCES app_users(id)
);
CREATE INDEX ix_message_chat_sender ON message_chat_records(sender_id,recipient_id,id);
CREATE INDEX ix_message_chat_recipient ON message_chat_records(recipient_id,sender_id,id);
CREATE TABLE message_read_positions (
 owner_id VARCHAR(36) NOT NULL, peer_id VARCHAR(36) NOT NULL, last_read_id BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(owner_id,peer_id),
 FOREIGN KEY(owner_id) REFERENCES app_users(id), FOREIGN KEY(peer_id) REFERENCES app_users(id)
);
CREATE TABLE message_teaching_notices (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, owner_id VARCHAR(36) NOT NULL, actor_id VARCHAR(36) NOT NULL,
 task_id VARCHAR(36) NOT NULL, kind VARCHAR(40) NOT NULL, title VARCHAR(150) NOT NULL,
 content VARCHAR(2000) NOT NULL, created_at VARCHAR(35) NOT NULL, is_read BOOLEAN NOT NULL DEFAULT FALSE,
 FOREIGN KEY(owner_id) REFERENCES app_users(id), FOREIGN KEY(actor_id) REFERENCES app_users(id),
 FOREIGN KEY(task_id) REFERENCES teaching_tasks(id)
);
CREATE INDEX ix_message_notices_owner ON message_teaching_notices(owner_id,id);
