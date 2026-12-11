-- 统一 outbox 与 programs 的排序规则。
-- programs.id 为 utf8mb4_0900_ai_ci，触发器中与 outbox.program_id 比较时若排序规则不同，
-- 部分客户端连接会报 Illegal mix of collations，导致业务写入失败。
ALTER TABLE program_search_outbox
  CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

ALTER TABLE program_search_sync_state
  CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
