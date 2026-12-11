# 数据库与迁移

业务数据层使用 MyBatis。local profile 使用 H2，mysql/dev/prod 使用 MySQL。模板为根 `.env.example`，本机配置在被忽略的 `backend/.local-data/`。

| 路径 | 内容 |
| --- | --- |
| `backend/src/main/resources/db/migration/h2/` | H2 Flyway SQL |
| `backend/src/main/resources/db/migration/mysql/` | MySQL Flyway SQL |
| `backend/src/main/java/com/kaoyan/ai/persistence/migration/` | Java 迁移 |
| `database/mysql/create-database.sql` | 建库脚本 |
| `database/model/` | 数据模型、建表和示例资料 |
| `database/import/` | 题库 JSON 和源数据 |
| `database/postgresql/enable-and-verify.sql` | pgvector 验证脚本 |

Flyway 脚本保留在后端 classpath，保证独立 JAR 构建与部署。不要复制一套迁移到根 database/migrations，也不要用模型快照覆盖既有业务库。此次未修改表、迁移版本或校验和，未执行清库、修复历史或题库重导入。

原根 `.local-data/` 的配置和离线 H2 文件复制到 `backend/.local-data/`；原文件与备份仍保留。后续以 backend 为运行工作目录，避免误建另一套 H2。临时启动验证使用单独数据库。

根 tools 和 scripts 的数据库配置读取路径改为 `backend/.local-data/`，题库源路径改为 `database/import/`。表资料见 [数据表说明](../database/数据表说明.md)，导入操作见 [practice-2027-import.md](practice-2027-import.md)。
