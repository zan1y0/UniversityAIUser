-- 管理端写接口统一引入乐观锁版本号：所有管理与自助资料变更都会递增 version，冲突时返回 409 VERSION_CONFLICT。
ALTER TABLE app_users ADD COLUMN version INT NOT NULL DEFAULT 1;
ALTER TABLE sys_roles ADD COLUMN version INT NOT NULL DEFAULT 1;
ALTER TABLE managed_settings ADD COLUMN version INT NOT NULL DEFAULT 1;