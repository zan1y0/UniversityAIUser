-- 推荐查询需要按“招生专业代码”前缀筛选，而代码只存在于 payload 的 programName 里。
-- 逐行 JSON_EXTRACT 会让优化器放弃索引（212k 行目录上实测 15s 以上），
-- 因此把代码物化成虚拟生成列并建复合索引，让代码分支只扫索引。
ALTER TABLE programs
  ADD COLUMN catalog_program_code VARCHAR(12)
    GENERATED ALWAYS AS (UPPER(LEFT(JSON_UNQUOTE(JSON_EXTRACT(payload, '$.programName')), 6))) VIRTUAL;

CREATE INDEX ix_programs_public_year_code ON programs (owner_id, catalog_year, catalog_program_code);
