-- 把筛选字段放入覆盖索引，计数无需读取数万条 LONGTEXT，也无需逐行解析 JSON。
ALTER TABLE programs
  ADD COLUMN catalog_major VARCHAR(100) GENERATED ALWAYS AS
    (JSON_UNQUOTE(JSON_EXTRACT(payload, '$.major'))) STORED,
  ADD COLUMN catalog_region VARCHAR(100) GENERATED ALWAYS AS
    (JSON_UNQUOTE(JSON_EXTRACT(payload, '$.region'))) STORED,
  ADD COLUMN catalog_difficulty VARCHAR(10) GENERATED ALWAYS AS
    (JSON_UNQUOTE(JSON_EXTRACT(payload, '$.difficulty'))) STORED,
  ADD COLUMN catalog_score DECIMAL(12,4) GENERATED ALWAYS AS
    (CAST(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(payload, '$.scoreLine')), 'null') AS DECIMAL(12,4))) STORED,
  DROP INDEX ix_programs_public_year_page,
  ADD INDEX ix_programs_public_year_page
    (owner_id, catalog_year, created_at, id, catalog_major, catalog_region, catalog_difficulty, catalog_score);
