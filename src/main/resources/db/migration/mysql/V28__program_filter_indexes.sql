-- 选校页要一次拿到年份、地区、专业、学校四个下拉列表，2026 年有 5 万多条快照。
-- 原有索引前缀是 (owner_id, catalog_year, created_at)，DISTINCT 专业名/地区只能退化成全表扫 LONGTEXT，
-- 单次 options 请求要 20 秒以上。补两条覆盖索引，让这两个 DISTINCT 走索引扫描。
ALTER TABLE programs
  ADD INDEX ix_programs_public_major (owner_id, catalog_year, catalog_major),
  ADD INDEX ix_programs_public_region (owner_id, catalog_year, catalog_region);
