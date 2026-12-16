-- 全局学校聚合及学校详情跨年份查询，不受原 owner/year/school 索引有效覆盖。
-- 先在恢复验证库执行并检查 EXPLAIN，再由本机/环境管理员执行。
-- 仅增加索引，不修改业务数据；不放入 Flyway 版本链，避免覆盖现有但本工作区缺失的 V34/V35。
ALTER TABLE programs
  ADD INDEX ix_programs_owner_school (owner_id, catalog_school),
  ALGORITHM=INPLACE, LOCK=NONE;
