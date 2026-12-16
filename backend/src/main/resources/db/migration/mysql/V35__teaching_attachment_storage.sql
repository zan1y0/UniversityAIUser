-- 教学附件改为存存储后端：库里只留存储键，file_content 保留（历史行仍从库里读）。
ALTER TABLE teaching_submission_attachments ADD COLUMN storage_key VARCHAR(255) NULL;
ALTER TABLE teaching_task_attachments ADD COLUMN storage_key VARCHAR(255) NULL;