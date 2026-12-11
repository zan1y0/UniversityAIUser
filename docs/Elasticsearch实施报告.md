# Elasticsearch 院校专业全文检索实施报告

- 实施日期：2026-12-09 至 2026-12-10
- 工程：`D:\STUDY\UniversityAIUser`（Spring Boot 3.3.5 / Java 17 / MyBatis / MySQL 8）
- Elasticsearch：9.5.7，安装于 `D:\Elastic\elasticsearch-9.5.7`
- 索引别名：`program-search`
- 当前索引：`program-search-v20261210084605312-492aacca`
- 状态：第一阶段功能已完成；已按《Elasticsearch 独立评估》整改前三项 P1（配置绑定、重建锁连接、索引清理安全）并完成真机复验；全量后端测试仍有既有失败，详见第 9 节。

## 1. 交付结论

已完成院校专业（programs）全文检索的第一阶段闭环：

1. 关键词检索接入 Elasticsearch，空关键词仍走原数据库结构化查询，行为不变。
2. 索引包含 2023—2027 共 212,323 条公开专业记录，使用内置 `cjk` 二元分词，不依赖额外分词插件。
3. 原筛选条件（年份、地区、专业、学校、难度、参考总分）在 ES 查询中保持数据库原有语义；分页、总数、字段结构与 `ProgramPage` 一致。
4. 通过 MySQL outbox + 触发器实现新增/更新/删除的最终一致同步，事务回滚不会把未提交数据写入索引。
5. 提供全量重建、别名原子切换、失败保留旧别名、启动重建失败退出等运维能力。
6. 前端查询页增加关键词输入与接口参数，契约、生成客户端和四份契约副本同步更新。
7. 已实测三组中文关键词、同步各场景、断连降级、重试恢复、重建失败与别名切换。

## 2. 环境与启动

### 2.1 版本与路径

| 组件 | 版本/路径 | 说明 |
|---|---|---|
| Elasticsearch | 9.5.7，`D:\Elastic\elasticsearch-9.5.7` | zip 发行版，首次启动自动启用安全配置 |
| ES 内置 JDK | OpenJDK 27.0.1.1 | `D:\Elastic\elasticsearch-9.5.7\jdk` |
| Kibana | 9.5.7，`D:\Elastic\kibana-9.5.7` | 本期未依赖 |
| 应用 JDK | 17，`C:\Program Files\Java\jdk-17` | Maven 默认 JDK 25，运行/编译需切到 17 |
| MySQL | 8.x，本地服务 | 库 `kaoyan_ai`，Flyway 已到 V30 |
| CA 证书 | `D:\Elastic\elasticsearch-9.5.7\config\certs\http_ca.crt` | 通过 `ES_CA_CERT` 指向 |

ES 9.x 首次启动会生成 TLS 证书、`elastic` 随机密码和 enrollment token。密码可重置：

```powershell
D:\Elastic\elasticsearch-9.5.7\bin\elasticsearch-reset-password.bat -u elastic
```

本机把连接信息放在未跟踪文件 `.local-data/es-local.properties`（`.gitignore` 已覆盖 `.local-data/`），包含：

```properties
ES_URL=https://127.0.0.1:9200
ES_USERNAME=elastic
ES_PASSWORD=<本机密码，不提交>
ES_CA_CERT=D:\Elastic\elasticsearch-9.5.7\config\certs\http_ca.crt
```

`application.yml` 通过 `spring.config.import` 可选导入该文件；文件不存在时 ES 功能保持关闭，应用仍可启动。

### 2.2 启动命令

```powershell
# 终端 1：Elasticsearch（前台运行，关闭窗口即停止）
cd D:\Elastic\elasticsearch-9.5.7
.\bin\elasticsearch.bat
```

```powershell
# 终端 2：应用（MySQL + ES + 同步 worker）
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:APP_ELASTICSEARCH_ENABLED = 'true'
$env:APP_ELASTICSEARCH_SYNC_ENABLED = 'true'
mvn -s D:\TOOLS\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml spring-boot:run `
  -Dspring-boot.run.profiles=mysql
```

默认值为关闭（`application.yml` 中 `enabled:false`、`sync.enabled:false`），未安装 ES 的机器不受影响；MySQL profile 不再强制开启。

### 2.3 当前运行状态

- 2026-12-10 08:46 完成重建后，节点名 `GREEN`，9200 监听，集群 green。
- 当前索引 `program-search-v20261210084605312-492aacca` 健康 green，212,323 文档，94.8 MB；旧索引 `program-search-v20261209232709` 保留用于回滚，别名只指向新索引。
- 报告完成后如不再需要，可关闭 ES 控制台；本报告不要求 ES 常驻。

## 3. 设计与数据流

### 3.1 查询路径

`GET /api/v1/schools/programs`（契约 `op019`，需要 JWT/Session）：

1. `keyword` 去首尾空白后为空：直接调用 `ProgramQueryRepository.search`，完全走原 SQL/H2 逻辑，不访问 ES。
2. `keyword` 非空：校验长度 ≤ 100、`page ≥ 1`、`1 ≤ pageSize ≤ 100`、`(page-1)*pageSize + pageSize ≤ 10000`，然后检查 ES 是否启用及就绪。
3. 就绪检查带缓存：可用缓存 5 秒，不可用缓存 1 秒，避免每次请求都探测集群。
4. 查询 ES 时保留原语义：
   - `year` 精确匹配；
   - `major`、`school` 是字面包含，不按分词匹配；
   - `region`、`difficulty` 精确匹配；
   - `score` 保留“分数线为空也算通过”的语义，即 `scoreLine` 不存在或 `scoreLine <= score`。
5. 返回 `{items,page,pageSize,total}`，`items` 是从 `_source.program` 取出的原始聚合 JSON，前端字段无需改动。
6. ES 未启用、未就绪、查询异常、返回结构异常时，统一返回 `503 DEPENDENCY_UNAVAILABLE`，消息为“全文搜索暂不可用，请稍后重试或使用筛选条件查询”；非空关键词不会静默退化为数据库模糊查询。

### 3.2 索引与分词

Mapping 定义在 `src/main/java/com/kaoyan/ai/infrastructure/search/ProgramSearchMapping.java`：

- `schoolName`、`programName`、`major`、`college`、`researchDirection`：`text` + `analyzer:cjk`，并带 `keyword` 子字段（`ignore_above:512`）。
- `programCode`、`programId`、`snapshotId`、`region`、`difficulty`：`keyword`。
- `year`、`enrollment`：`integer`；`scoreLine`、`admissionRatio`：`double`。
- `program`、`sources`：`object` + `enabled:false`，只作为原始快照存储，不参与索引。
- `dynamic:false`，1 分片、0 副本（单机开发配置）。

`cjk` 是 ES 内置分析器，对中文按二元组切分。实测：

```text
analyzer=cjk, text=计算机技术
tokens=["计算","算机","机技","技术"]
```

因此“计算机”“计算机技术”都能命中，不依赖 IK 等第三方插件。

### 3.3 相关性排序

`ElasticsearchHttpGateway.search` 使用：

```json
{
  "query": {
    "bool": {
      "must": [{
        "multi_match": {
          "query": "<keyword>",
          "type": "cross_fields",
          "operator": "and",
          "fields": ["schoolName^4", "programName^3", "major^3", "college^2", "researchDirection"]
        }
      }],
      "filter": ["year", "major.keyword wildcard", "schoolName.keyword wildcard", "region", "difficulty", "score"]
    }
  },
  "sort": [{"_score": "desc"}, {"programId": "asc"}]
}
```

学校名权重最高，其次专业/专业名，再是院系、研究方向；同分按 `programId` 升序保证分页稳定。

### 3.4 增量同步

`programs` 是 JSON 聚合表，业务写入在同一事务内完成。迁移 `V29__program_search_outbox.sql` 增加：

- `program_search_outbox(id, program_id, status, attempts, next_attempt_at, last_error, created_at)`；
- `program_search_sync_state(id, maintenance)`；
- `AFTER INSERT/UPDATE/DELETE ON programs` 三个触发器，仅登记 `owner_id='public'` 的变更；同一 `program_id` 已有 `PENDING` 事件时不重复登记。

`ProgramSearchOutboxWorker` 每秒批量取待处理事件（默认 200 条，最多 10 轮），按 `program_id` 重新读取数据库当前公开状态，再 bulk upsert 或 delete。因此：

- 事件只携带 id，旧事件不会把旧内容写回索引；
- 同一 program 的多次修改最终收敛到最新状态；
- 事务回滚时触发器随事务回滚，不产生事件；
- 失败按 2/4/8/16/32/60 秒退避（数据库时间计算，避免应用与数据库时区不一致），10 次后标记 `FAILED` 并保留 `last_error`；
- 每天清理 7 天前 `DONE` 事件。

迁移 `V27` 给 `programs` 增加生成列 `catalog_school` 和 `(owner_id,catalog_year,catalog_school)` 索引，`V28` 增加专业/地区覆盖索引，解决选校页下拉选项对 `LONGTEXT` 的全表扫描；`ProgramQueryMapper` 的学校筛选和 options 学校列表也改走生成列。

### 3.5 全量重建与别名切换

`ProgramSearchRebuildService.rebuild()`：

1. 在一条专用 `Connection` 上执行 `GET_LOCK('program_search_rebuild',0)` 防止并发重建；后续 `RELEASE_LOCK`、`maintenance` 读写都在同一会话内完成，避免连接池换连接导致锁失效；
2. 创建唯一索引 `program-search-v<yyyyMMddHHmmssSSS>-<8位随机>`（毫秒 + 随机后缀），避免同秒重建重名；
3. 按 `id` 游标批量读取 `owner_id='public'` 的 programs（每批 500），bulk 写入新索引；
4. 刷新后执行 `SELECT COUNT(*) FROM programs WHERE owner_id='public' AND id <= ?` 核对数量，不一致则失败；
5. 原子 `_aliases` 操作：移除旧索引上的 `program-search`，把别名指向新索引；
6. 成功后才清理旧索引；失败或别名请求超时后先查询 `GET /_alias/<alias>`：只有“新索引确实由本次创建、且确认未指向新索引”时才删除，状态未知则保留索引交人工处理；
7. `maintenance` 标记控制重建期间增量事件是否暂停/补处理；启动时仅在拿到锁时把上次中断遗留的 `maintenance=1` 恢复为 0，拿不到锁说明有活跃重建，保留标记并让本次启动重建失败。

启动参数：

```powershell
$env:APP_ELASTICSEARCH_ENABLED='true'
$env:APP_ELASTICSEARCH_REBUILD_ON_STARTUP='true'
$env:APP_ELASTICSEARCH_REBUILD_EXIT='true'   # 重建后退出，适合运维脚本
```

## 4. 实际改动文件

> 工作区原本已有大量未提交的 Kafka/学习推荐/题库等改动与未跟踪文件，不属于本次 Elasticsearch 工作；本次没有提交、重置或清理它们。下列仅列出本次新增或修改的文件。

### 4.1 后端主代码

| 文件 | 作用 |
|---|---|
| `src/main/java/com/kaoyan/ai/infrastructure/search/ElasticsearchProperties.java` | `app.elasticsearch.*` 配置绑定，`sync.enabled/batch-size` 为嵌套对象；默认关闭 |
| `.../search/ElasticsearchHttpGateway.java` | JDK `HttpClient` 直连 ES REST：TLS/CA、Basic Auth、就绪检查、建/删索引、bulk、search、alias 切换与 `aliasPointsTo` 查询 |
| `.../search/ProgramSearchGateway.java` | 网关接口，便于单测替换 |
| `.../search/ProgramSearchDocument.java` | 从 program JSON 构造索引文档，兼容新旧字段名 |
| `.../search/ProgramSearchMapping.java` | 索引 mapping 唯一来源 |
| `.../search/ProgramSearchQuery.java` | 查询条件 record |
| `.../search/ProgramSearchResult.java` | 命中 items + total |
| `.../search/SearchBulkException.java`、`SearchUnavailableException.java` | 同步/查询异常类型 |
| `src/main/java/com/kaoyan/ai/service/program/ProgramSearchService.java` | 关键词入口、参数校验、空关键词回退、503 降级 |
| `.../service/program/ProgramSearchRebuildService.java` | 全量重建、同连接锁、唯一索引名、数量核对、安全别名切换与失败清理、启动中断恢复 |
| `.../service/program/ProgramSearchRebuildRunner.java` | 启动时可选重建，失败退出 |
| `.../service/program/ProgramSearchOutboxWorker.java` | outbox 消费、批量 upsert/delete、退避、清理 |
| `src/main/java/com/kaoyan/ai/service/catalog/CatalogService.java` | `op019` 改走 `ProgramSearchService` |
| `src/main/java/com/kaoyan/ai/persistence/repository/ProgramQueryRepository.java` | 增加 school 筛选和 options.schools，空关键词仍用原查询 |
| `src/main/java/com/kaoyan/ai/persistence/mapper/ProgramQueryMapper.java` | count/page 增加 school 参数，新增 schools 查询 |
| `src/main/resources/mapper/ProgramQueryMapper.xml` | 学校 `LOCATE` 筛选、`DISTINCT catalog_school` |

### 4.2 配置与数据库迁移

| 文件 | 作用 |
|---|---|
| `src/main/resources/application.yml` | 导入 `.local-data/es-local.properties`；新增 `app.elasticsearch.*`，默认 false |
| `src/main/resources/db/migration/mysql/V27__program_school_column.sql` | 生成列 `catalog_school` + 学校索引 |
| `.../mysql/V28__program_filter_indexes.sql` | 专业/地区覆盖索引 |
| `.../mysql/V29__program_search_outbox.sql` | outbox/state 表 + 三个触发器 |
| `.../mysql/V30__program_search_outbox_collation.sql` | outbox 表统一 `utf8mb4_unicode_ci`，修复触发器字符串比较排序规则冲突 |
| `src/main/resources/db/migration/h2/V26__program_search_outbox.sql` | H2 对应 outbox 表，保证本地/契约测试可启动 |

### 4.3 契约与前端

| 文件 | 作用 |
|---|---|
| `contracts/openapi.json`、`contracts/openapi.yaml` | `op019` 增加 `keyword`（1–100 字，可选） |
| `src/main/resources/contract/openapi.json` | 运行时契约同步 |
| `src/main/resources/static/contract/openapi.json` | 静态契约同步 |
| `frontend/contracts/openapi.json`、`.yaml`、`frontend/src/api/generated.ts`、`contract-data.json` | 前端契约与生成类型同步 |
| `C:\Users\jack\Desktop\UniversityAIUserPage-main\src\components\SchoolProgramSearch.vue` | 关键词输入、请求参数、错误提示；清空关键词后仍按结构化条件查询 |

> 前端页面工程不在本仓库内（位于桌面独立目录），本仓库同步的是契约与生成客户端。

### 4.4 测试

| 文件 | 用例 |
|---|---|
| `src/test/java/com/kaoyan/ai/infrastructure/search/ProgramSearchDocumentTests.java` | 文档字段映射、缺失字段容错（2 个） |
| `src/test/java/com/kaoyan/ai/infrastructure/search/ElasticsearchPropertiesBindingTests.java` | 验证 YAML 中 `sync.enabled/sync.batch-size` 确实绑定到嵌套 `Sync`（1 个） |
| `src/test/java/com/kaoyan/ai/service/program/ProgramSearchServiceTests.java` | 空关键词回退、长度/分页校验、503、总数（5 个） |
| `src/test/java/com/kaoyan/ai/service/program/ProgramSearchOutboxWorkerTests.java` | upsert/delete、失败退避、幂等（3 个） |
| `src/test/java/com/kaoyan/ai/service/program/ProgramSearchRebuildServiceTests.java` | 修复回归：锁占用时 maintenance 保留、中断恢复、别名未知不删索引、失败清理、成功切换、并发实例（6 个） |
| `src/test/java/com/kaoyan/ai/ProgramQueryMysqlTests.java` | MySQL 学校筛选/options 的集成用例补充 |

## 5. 索引实测

2026-12-10 08:46 完成重建后实测：

```text
GET /
version=9.5.7, cluster_name=elasticsearch

GET /_alias/program-search
program-search -> program-search-v20261210084605312-492aacca

GET /program-search-v20261210084605312-492aacca/_count
count=212323

GET /_cat/indices/program-search*
health=green, docs.count=212323, store.size=94.8mb
```

分年数量与 MySQL 一致：

| 年份 | 文档数 |
|---|---:|
| 2023 | 52,089 |
| 2024 | 52,999 |
| 2025 | 53,785 |
| 2026 | 53,442 |
| 2027 | 8 |
| 合计 | 212,323 |

`schoolName` mapping 实测：

```json
{"type":"text","fields":{"keyword":{"type":"keyword","ignore_above":512}},"analyzer":"cjk"}
```

## 6. 查询实测

以下均通过应用接口（`GET /api/v1/schools/programs`）实测，`year=2025`，返回总数与首条如下：

| # | 查询条件 | 返回总数 | 首条 | 接口耗时 |
|---|---|---:|---|---:|
| 1 | `keyword=金融` | 650 | 厦门大学 / 金融 / 福建 / 330 | 18 ms |
| 2 | `keyword=临床医学` | 3,237 | 河北工程大学 / 临床医学 / 河北 / 297 | 21 ms |
| 3 | `keyword=计算机` + `region=江苏` + `difficulty=medium` + `score=350` | 65 | 中国矿业大学 / 计算机技术 / 江苏 / 342 | 18 ms |

补充验证：

- `keyword=计算机技术` 且 `year=2025` 命中 414 条（关键词还匹配学校/专业名等字段）；同条件按 `major` 字面包含过滤为 413 条，与数据库一致。
- 空关键词 `year=2025` 返回数据库原结果 53,785 条，不访问 ES。
- 关键词超过 100 字返回 400 `INVALID_REQUEST`。
- 分页超过 10,000 窗口返回 400 `INVALID_REQUEST`。
- ES 不可用时，非空关键词返回 503：

```json
{"code":"DEPENDENCY_UNAVAILABLE","message":"全文搜索暂不可用，请稍后重试或使用筛选条件查询"}
```

复现示例：

```powershell
curl.exe --ssl-no-revoke --cacert $env:ES_CA_CERT `
  -u "elastic:$env:ES_PASSWORD" `
  -H "Content-Type: application/json" `
  "https://127.0.0.1:9200/program-search/_search?pretty" `
  -d '{"size":1,"track_total_hits":true,"query":{"bool":{"must":[{"multi_match":{"query":"金融","type":"cross_fields","operator":"and","fields":["schoolName^4","programName^3","major^3","college^2","researchDirection"]}}],"filter":[{"term":{"year":2025}}]}}}'
```

## 7. 同步与容错实测

### 7.1 全量重建成功

- 重建生成 `program-search-v20261210084605312-492aacca`，写入 212,323 条，耗时 26.4 秒（`durationMs=26447`）。
- 刷新后与 MySQL `COUNT(*) WHERE owner_id='public'` 核对一致，`_count=212323`。
- 别名从旧索引原子切到新索引；查询通过别名继续可用。旧索引 `program-search-v20261209232709` 保留用于回滚，不再被别名引用。

### 7.2 新增、更新、删除

使用 MySQL 事务直接操作 `programs` 验证（验证后已清理测试数据）：

| 场景 | 结果 |
|---|---|
| 新增公开记录 | 触发器生成 1 条 `PENDING` 事件；worker 消费后 ES `_version=1` 文档出现 |
| 更新记录 | 同 id 再次入队；消费后 `_version=2`，字段为新值 |
| 删除记录 | 消费后 `GET /program-search/_doc/<id>` 返回 `found=false` |
| 事务回滚 | 回滚后 `programs` 行数 0、outbox 行数 0、索引无残留 |

期间 `program_search_sync_state.maintenance=0`，事件最终为 `DONE`。

### 7.3 重试与恢复

- 将应用指向错误端口 `9299`，制造 ES 断连。
- 事件失败后 `attempts` 增加，`next_attempt_at` 按数据库时间退避；验证时观察到下一次约 3 秒后重试。
- 恢复正确 ES 地址并重启后，同一 `PENDING` 事件在 `attempts=2` 时被消费为 `DONE`，文档可检索。
- 修复前曾因应用与数据库时区不一致导致“立即重试”，已改为 `TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3))`，不再依赖 JVM 时区。

### 7.4 断连降级

- 以 `APP_ELASTICSEARCH_ENABLED=false` 启动应用：空关键词正常走数据库；非空关键词返回 503，不返回空结果冒充成功。
- 应用侧对 `SearchUnavailableException`、连接失败、返回体缺少 `program` 字段统一转 503。
- 就绪检查失败缓存 1 秒，避免集群故障时每个请求都等待超时。

### 7.5 重建失败

以错误 ES 地址（`https://127.0.0.1:9299`）、`rebuild-on-startup=true`、`rebuild-exit=true` 启动：

```text
ERROR ProgramSearchRebuildRunner : 启动重建失败：Elasticsearch 集群不可用
[ERROR] Process terminated with exit code: 1
```

结果：

- 进程退出码 1，符合运维脚本预期；
- 别名 `program-search` 未改变，仍指向 `program-search-v20261210084605312-492aacca`；
- 未创建新索引，也没有半成品别名；
- `maintenance` 保持 0。

### 7.6 别名切换

- 成功重建时 `_aliases` 一次性执行 `remove` 旧索引 + `add` 新索引，查询无中断。
- 实测别名只指向当前 `program-search-v20261210084605312-492aacca`，不存在一个别名指向多个索引。
- 重建失败时不会执行 alias 操作；只有确认新索引未被别名引用且由本次创建时才删除，别名状态未知时保留索引并交给人工处理。

### 7.7 并发重建与中断恢复

- 两个实例同时以 `rebuild-on-startup=true` 启动：第一个实例（pid 4740）创建 `program-search-v20261210084605312-492aacca` 并完成重建；第二个实例（8082）日志输出“检测到正在运行的重建任务，保留 maintenance 标记”，随后以“启动重建失败：已有重建任务在运行”退出。
- 第二个实例没有创建新索引，也没有把 `maintenance` 误清为 0；第一个实例完成后 `maintenance=0`。
- 手工模拟进程在重建中被杀（`maintenance=1`、无锁），重启应用后自动恢复为 0，日志为“检测到上次重建中断遗留的 maintenance=1，已恢复为 0”；若重启时锁仍被活跃实例持有，则保留标记并让本次重建失败。
- 对应单测 `ProgramSearchRebuildServiceTests` 覆盖锁占用、中断恢复、别名未知不删除、失败清理、成功切换与并发实例 6 个场景。

## 8. 数据库一致性

- ES 文档数 212,323 与 MySQL `programs WHERE owner_id='public'` 一致。
- 分年计数与 MySQL 一致（见第 5 节）。
- 关键词/结构化组合过滤的计数与数据库查询一致（如 `major` 包含“计算机技术”且 2025 年为 413）。
- outbox 只记录公开记录；个人记录（`owner_id != 'public'`）不进入公共索引。
- 原始 `program` 完整保存在 `_source.program`，接口返回字段与数据库原聚合一致，不需要第二套 DTO。

## 9. 测试与构建

### 9.1 后端

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17'
mvn -s D:\TOOLS\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test
```

本次全量结果：

```text
Tests run: 170, Failures: 19, Errors: 0, Skipped: 34
BUILD FAILURE
```

失败分布（均为既有集成测试，与搜索无关）：

| 测试类 | 失败数 |
|---|---:|
| `AuthIntegrationTests` | 1 |
| `BackendContractTests` | 9 |
| `BackendModelFlowTests` | 3 |
| `MessagingIntegrationTests` | 2 |
| `RbacIntegrationTests` | 4 |
| 合计 | 19 |

典型失败原因：

- `controllerRoutesMatchPublishedContract`：应用实际路由比 `contracts/openapi.json` 多出 behavior/preferences 等 12 条，是既有契约滞后；`scripts/sync-contract.py --check` 同样报告这 12 条 missing，不是本次新增路由。
- `BackendContractTests` 的 job 类用例等待异步 job 完成超时；`RbacIntegrationTests`/`MessagingIntegrationTests` 的教师任务接口返回 500，均为既有业务链路问题。
- `BackendModelFlowTests` 的模型调用超时/取消断言失败。

首轮基线为 147 tests / 15 failures / 16 errors / 34 skipped；前三项整改前为 163 tests / 19 failures / 0 errors / 34 skipped；本轮整改后为 170 tests / 19 failures / 0 errors / 34 skipped。新增的 7 个测试来自 `ProgramSearchRebuildServiceTests`（6）和 `ElasticsearchPropertiesBindingTests`（1），失败集合与整改前一致；**没有 ProgramSearch 相关失败**。

搜索/同步相关单测 17 个全部通过：

```text
ProgramSearchDocumentTests             Tests run: 2, Failures: 0, Errors: 0
ProgramSearchServiceTests              Tests run: 5, Failures: 0, Errors: 0
ProgramSearchOutboxWorkerTests         Tests run: 3, Failures: 0, Errors: 0
ProgramSearchRebuildServiceTests       Tests run: 6, Failures: 0, Errors: 0
ElasticsearchPropertiesBindingTests    Tests run: 1, Failures: 0, Errors: 0
```

### 9.2 前端

在桌面前端工程 `C:\Users\jack\Desktop\UniversityAIUserPage-main`：

```text
npm run typecheck  -> exit 0
npm run build      -> exit 0
```

构建时因本机 esbuild 临时文件权限问题，将 `TEMP`/`TMP` 指向工作区内 `.work/tmp` 后通过；该问题与本次代码无关。

契约重新生成成功（171 个 operation、385 个 schema），`op019` 的 `keyword` 已进入生成类型；页面已包含关键词输入、100 字上限、提交参数和错误展示。

### 9.3 未纳入通过的检查

- `python scripts/sync-contract.py --check` 仍失败：报告 12 条既有路由未发布到契约。该问题在本次改动前已存在；修复它会改动大量无关契约，未在本期扩大范围。
- 没有做浏览器 E2E/视觉回归；只做了类型检查和生产构建。
- 没有把 ES 集成测试放进 CI（当前单测通过 mock 网关验证逻辑）。

## 10. 配置项

| 配置 | 环境变量 | 默认 | 说明 |
|---|---|---|---|
| `app.elasticsearch.enabled` | `APP_ELASTICSEARCH_ENABLED` | false | 总开关 |
| `app.elasticsearch.url` | `ES_URL` | `https://127.0.0.1:9200` | 集群地址 |
| `app.elasticsearch.username` | `ES_USERNAME` | `elastic` | Basic Auth 用户 |
| `app.elasticsearch.password` | `ES_PASSWORD` | 空 | 不写仓库 |
| `app.elasticsearch.ca-cert` | `ES_CA_CERT` | 空 | 自签 CA 路径 |
| `app.elasticsearch.index-alias` | `APP_ELASTICSEARCH_INDEX_ALIAS` | `program-search` | 查询别名 |
| `app.elasticsearch.index-prefix` | `APP_ELASTICSEARCH_INDEX_PREFIX` | `program-search-v` | 重建索引前缀 |
| `app.elasticsearch.max-result-window` | `APP_ELASTICSEARCH_MAX_RESULT_WINDOW` | 10000 | 分页上限 |
| `app.elasticsearch.sync.enabled` | `APP_ELASTICSEARCH_SYNC_ENABLED` | false | 增量 worker 开关 |
| `app.elasticsearch.sync.batch-size` | `APP_ELASTICSEARCH_SYNC_BATCH_SIZE` | 200 | 每轮事件数 |
| `app.elasticsearch.rebuild-on-startup` | `APP_ELASTICSEARCH_REBUILD_ON_STARTUP` | false | 启动重建 |
| `app.elasticsearch.rebuild-exit` | `APP_ELASTICSEARCH_REBUILD_EXIT` | false | 重建后退出 |

## 11. 回滚方案

1. **只关闭检索**：`APP_ELASTICSEARCH_ENABLED=false` 并重启应用。关键词请求返回 503，前端提示改用筛选条件；空关键词和原结构化查询不受影响。
2. **回滚代码**：还原 `CatalogService` 的 `op019` 分支、删除 `infrastructure/search` 与 `service/program`、还原 `ProgramQuery*`、`application.yml` 和契约；数据库迁移已执行的部分不需要删除（新增列/索引/outbox 表对原查询无副作用）。
3. **回滚索引**：把 `program-search` 别名指回旧索引（若保留）；没有旧索引时重新执行全量重建。
4. **停用 ES**：停止 `elasticsearch.bat` 进程即可，应用侧会自动进入 503 降级。

## 12. 已知限制与未完成项

1. **全量后端测试未全绿**：19 个既有失败集中在 Auth/契约/模型/消息/权限集成测试，没有搜索用例失败；本期未修复这些历史问题。
2. **契约路由漂移 12 条**：`sync-contract --check` 仍失败，属于既有契约滞后；`keyword` 参数本身已同步到四份契约副本。
3. **未使用官方 ES Java Client**：为不引入额外 Jackson/HTTP 依赖，使用 JDK 17 `HttpClient` 直连 REST；已按 9.5.7 实际接口验证。若后续需要官方客户端特性（如 DSL 构建器、重试策略），可替换网关实现。
4. **未接入同义词/拼音/停用词**：当前只使用内置 `cjk` 二元分词；对“计算机”“计科”等同义表达不做扩展。
5. **单节点、0 副本**：当前 mapping 为开发配置；生产应至少 2 副本、独立数据/日志路径，并配置快照仓库。
6. **Windows 服务化未做**：ES 目前靠控制台/`elasticsearch.bat` 启动，未注册 Windows 服务；生产需服务化与开机自启。
7. **安全配置为本地自签**：密码和 CA 只在本机 `.local-data`；生产需密钥管理、轮换、最小权限账号（不要长期使用 `elastic` 超级用户）。
8. **前端未做 E2E**：只完成类型检查、生产构建和接口联调；未跑浏览器自动化。
9. **重建期间的一致性**：已修复锁连接、启动中断恢复和安全清理；极端情况下（别名切换请求超时且无法查询 ES 状态）会保留新索引交人工确认，outbox 仍按 `maintenance` 补处理。
10. **未做压测**：三组查询为功能验证，未测高并发、慢查询、bulk 背压和大索引分片规划。
11. **独立评估 P2 未整改**：ready 失败缓存 1 秒可能延迟恢复；关键词大小写敏感；`programCode` 未入索引；ES `timed_out` 未单独映射为 503；契约 12 条既有路由漂移。以上不影响本次 P1 验收，建议后续迭代处理。

## 13. 验收对照

| 任务要求 | 完成情况 |
|---|---|
| 安装并启动 ES 9.x | 9.5.7 已安装并启动，记录路径/启动方式 |
| 索引 programs 全量数据 | 212,323 条，分年数量与 MySQL 一致 |
| 中文分词可检索 | `cjk` 实测“计算机技术”→计算/算机/机技/技术 |
| 关键词 + 结构化筛选 + 分页 | 已实现，计数与数据库一致 |
| 新增/更新/删除同步 | 已实测，`_version` 1→2，删除 `found=false` |
| 事务回滚不脏写 | 已实测，行/outbox/索引均无残留 |
| 断连 503、不假装成功 | 已实测 |
| 重试恢复 | 已实测，`attempts=2` 后 `DONE` |
| 重建失败保留旧别名 | 已实测，退出码 1，别名不变，不残留新索引 |
| 并发重建互斥/中断恢复 | 已实测：第二实例失败退出且不误清 maintenance；中断遗留状态重启可恢复 |
| 别名切换 | 已实测，原子切换 |
| 前端关键词查询 | 已实现并通过 typecheck/build |
| 契约更新 | `keyword` 已同步四份副本和生成客户端 |
| 测试 | 搜索/同步单测 17/17 通过；全量套件 19 个既有失败 |
| 实施报告 | 本文件 |

## 14. 关键证据文件

| 文件 | 内容 |
|---|---|
| `target/rebuild-fail.log` | 首次重建失败、退出码 1 |
| `target/app-recover.log` | 恢复 ES 后启动与同步 worker |
| `target/app-unreachable.log` | 错误地址/503 场景 |
| `target/app-verify-disabled.log` | ES 关闭时启动 |
| `target/test-full2.log` | 整改前全量测试输出 |
| `target/test-full3.log` | 整改后全量测试输出 |
| `target/surefire-reports/` | 各测试类报告 |
| `target/es-start.out.log` | 本次 ES 启动日志 |

> 测试用临时账号已在验收后删除；日志中的密码/令牌不应复制到工单或文档。

实现完成，等待独立验收。
