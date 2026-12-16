-- 对账补偿入队时按业务来源/ID/待处理状态去重，避免积压时逐项扫描整张 Outbox。
-- 先在恢复验证库执行，再应用于目标本机库；仅增加二级索引。
ALTER TABLE global_search_outbox
  ADD INDEX ix_global_search_source_pending (source_table, biz_id, status),
  ALGORITHM=INPLACE, LOCK=NONE;
