-- 学校名放进生成列并单独建索引：选校筛选不再逐行解析 LONGTEXT，学校列表也能走索引。
ALTER TABLE programs
  ADD COLUMN catalog_school VARCHAR(120) GENERATED ALWAYS AS
    (JSON_UNQUOTE(JSON_EXTRACT(payload, '$.schoolName'))) STORED,
  ADD INDEX ix_programs_public_school (owner_id, catalog_year, catalog_school);
