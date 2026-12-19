-- 敏感文本字段改为密文存储：AES-256-GCM 密文为 Base64，体积约为原文的 1.4 倍。
-- 聊天正文与教学通知正文最多 2000 字符（UTF-8 最坏 3 字节/字符），按 8192 预留；留言 200 字符、标题 150 字符按 1024 预留。
ALTER TABLE message_friend_requests MODIFY COLUMN greeting VARCHAR(1024) NOT NULL;
ALTER TABLE message_chat_records MODIFY COLUMN content VARCHAR(8192) NOT NULL;
ALTER TABLE message_teaching_notices MODIFY COLUMN title VARCHAR(1024) NOT NULL;
ALTER TABLE message_teaching_notices MODIFY COLUMN content VARCHAR(8192) NOT NULL;