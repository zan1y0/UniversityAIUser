-- 与原 Jackson asDouble 比较一致，不把契约允许的小数分数截为四位。
ALTER TABLE programs
  MODIFY COLUMN catalog_score DOUBLE GENERATED ALWAYS AS
    (CAST(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(payload, '$.scoreLine')), 'null') AS DOUBLE)) STORED;
