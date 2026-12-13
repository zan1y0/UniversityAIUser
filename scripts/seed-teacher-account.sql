-- 本地 H2 补一个可登录的老师账号（项目里老师账号本来只能走邀请邮件激活，本地无 SMTP）
-- 用法：先停后端释放库锁，再执行
--   java -cp <h2.jar> org.h2.tools.RunScript -url "jdbc:h2:file:./.local-data/kaoyan;MODE=MySQL;DATABASE_TO_LOWER=TRUE" -user sa -password "" -script scripts/seed-teacher-account.sql
-- 然后在 5174 用 teacher@example.test / 学生账号同密码 登录，进入 /teacher

-- 幂等：先清掉旧数据
DELETE FROM teaching_class_members WHERE class_id = '60000000-0000-4000-8000-000000000001';
DELETE FROM teaching_classes WHERE id = '60000000-0000-4000-8000-000000000001';
DELETE FROM teacher_accounts WHERE user_id = '10000000-0000-4000-8000-000000000009';
DELETE FROM sys_user_roles WHERE user_id = '10000000-0000-4000-8000-000000000009';
DELETE FROM app_users WHERE id = '10000000-0000-4000-8000-000000000009';

-- 复用学生账号的 BCrypt 口令，保证和学生同一个密码
INSERT INTO app_users(id, login_name, email, display_name, password_hash, account_status, email_verified_at, terms_accepted_at)
SELECT '10000000-0000-4000-8000-000000000009',
       'teacher:10000000-0000-4000-8000-000000000009',
       'teacher@example.test',
       '王老师',
       password_hash,
       'ENABLED',
       CURRENT_TIMESTAMP,
       CURRENT_TIMESTAMP
FROM app_users WHERE email = 'student@example.test';

-- 角色与旧版登录表（/auth 的 legacy 分支会查 teacher_accounts）
INSERT INTO sys_user_roles(user_id, role_code) VALUES ('10000000-0000-4000-8000-000000000009', 'TEACHER');
INSERT INTO teacher_accounts(user_id, login_name, password_hash)
SELECT '10000000-0000-4000-8000-000000000009', 'teacher1', password_hash
FROM app_users WHERE id = '10000000-0000-4000-8000-000000000009';

-- 一个演示班，把已有学生拉进去，老师端不至于空着
INSERT INTO teaching_classes(id, teacher_id, class_code, class_name) VALUES
 ('60000000-0000-4000-8000-000000000001', '10000000-0000-4000-8000-000000000009', 'KY2026', '本地演示班');
INSERT INTO teaching_class_members(class_id, student_id) VALUES
 ('60000000-0000-4000-8000-000000000001', '10000000-0000-4000-8000-000000000001');
