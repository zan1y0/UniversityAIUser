-- JSON 保持原契约；生成列随 payload 写入自动更新，兼容导入脚本和既有写路径。
ALTER TABLE programs
  ADD COLUMN catalog_year INT GENERATED ALWAYS AS
    (CAST(JSON_UNQUOTE(JSON_EXTRACT(payload, '$.year')) AS UNSIGNED)) STORED,
  ADD INDEX ix_programs_public_year_page (owner_id, catalog_year, created_at, id);
