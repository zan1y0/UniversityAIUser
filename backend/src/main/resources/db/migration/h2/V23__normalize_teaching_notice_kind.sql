-- 归一历史教学通知类型：早期版本曾把事件名 teaching.task.* 直接写进 kind，
-- 当前契约与代码统一为 task.assigned / task.submitted / task.graded / task.completed / task.cancelled。
UPDATE message_teaching_notices
SET kind = REPLACE(kind, 'teaching.task.', 'task.')
WHERE kind LIKE 'teaching.task.%';
