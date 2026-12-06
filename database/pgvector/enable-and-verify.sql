-- 在需要向量能力的目标数据库中，以有权安装扩展的账号执行。
-- pgvector 文件必须已安装到 PostgreSQL 服务端。
-- 扩展会保留；测试表和索引仅在当前事务中存在。
CREATE EXTENSION IF NOT EXISTS vector;

SELECT current_database() AS database_name, extversion AS vector_version
FROM pg_extension WHERE extname = 'vector';

BEGIN;
CREATE TEMP TABLE pgvector_install_probe (
    id integer PRIMARY KEY,
    embedding vector(3) NOT NULL
) ON COMMIT DROP;

INSERT INTO pgvector_install_probe VALUES
    (1, '[1,0,0]'), (2, '[0,1,0]'), (3, '[0.9,0.1,0]');

CREATE INDEX ON pgvector_install_probe USING hnsw (embedding vector_cosine_ops);

SELECT id, embedding <=> '[1,0,0]'::vector AS cosine_distance
FROM pgvector_install_probe
ORDER BY cosine_distance, id;

DO $$
DECLARE
    nearest_id integer;
BEGIN
    SELECT id INTO nearest_id FROM pgvector_install_probe
    ORDER BY embedding <=> '[1,0,0]'::vector LIMIT 1;
    IF nearest_id IS DISTINCT FROM 1 THEN
        RAISE EXCEPTION 'pgvector 最近邻验证失败';
    END IF;
    RAISE NOTICE 'pgvector 向量存储、余弦距离、HNSW 索引创建和最近邻查询验证通过';
END $$;
ROLLBACK;
