-- 本地演示：学生已把「王老师」设为指导老师，老师端才能读取学习概况与学生模型掌握度。
-- 真实流程由学生在「老师与班级」点「授权指导」（op093）写入同一条关系；这里是本地种子数据。
-- 用法：先停后端释放 H2 文件锁，再执行
--   java -cp <h2.jar> org.h2.tools.RunScript -url "jdbc:h2:file:./backend/.local-data/kaoyan;MODE=MySQL;DATABASE_TO_LOWER=TRUE" -user sa -password "" -script scripts/seed-teacher-student-link.sql

MERGE INTO teacher_students (teacher_id, student_id, status) KEY(teacher_id, student_id)
VALUES ('10000000-0000-4000-8000-000000000009',
        '10000000-0000-4000-8000-000000000001',
        'active');
