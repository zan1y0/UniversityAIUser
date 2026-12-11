# Elasticsearch 独立评估

> 历史说明（2026-12-11）：本文为 2026-12-10 的独立评估快照，表中「桌面 UniversityAIUserPage-main」等路径描述当时状态；现状以仓库 `frontend/` 与最新测试结果为准。

评估日期：2026-12-10。评估对象：当前两个工作区实际文件及《Elasticsearch实施报告.md》。

结论：基础院校专业全文搜索已实际落地，可用于开发演示；暂不通过第一期最终验收。可靠同步存在已复现的配置问题，重建互斥和失败保护仍需修复并补测。不能沿用报告“第一阶段功能已完成”的无条件结论。

本次只检查和验证，没有修复业务代码，没有重建索引、切换别名、停止服务或修改业务数据。

## 已独立验证

| 项目 | 本次证据 | 评价 |
| --- | --- | --- |
| ES 服务 | 使用本机已有 CA 和凭据只读访问，版本 9.5.7 | 与报告一致 |
| 别名及数据 | program-search → program-search-v20261209232709；count=212323 | 当前索引确实存在；本次未重新查询 MySQL，不能独立确认此刻两边数据一致 |
| 中文查询 | 直接请求实际 ES：2025 年“金融”650、“临床医学”3237、“计算机”1512；无超时、无失败分片 | 基础检索确实可用；本次没有通过登录后的应用 HTTP 接口完整复测 |
| 搜索测试 | Java 17、Maven 离线执行 ProgramSearchDocumentTests、ProgramSearchServiceTests、ProgramSearchOutboxWorkerTests | 10/10 通过 |
| 实际前端 | 桌面 UniversityAIUserPage-main 的关键词输入和参数已接入；npm run build | typecheck 通过；默认临时目录权限失败，改为项目内 .work/tmp 后构建通过 |
| 契约检查 | python scripts/sync-contract.py --check | 失败，12 条已实现路由未发布 |
| 后端全量结果 | 检查已有 target/test-full2.log | 163 tests / 19 failures / 0 errors / 34 skipped；本次没有重跑全量套件 |
| 原始基线 | 检查 .local-data/es-baseline-tests.log | 确有 147 tests / 15 failures / 16 errors / 34 skipped；不能仅凭汇总证明目前每一个失败都与搜索无关 |

## 必须修复的问题

### 1. P1：同步配置不能按报告的 YAML 层级正确绑定（已复现）

位置：`backend/src/main/resources/application.yml:174`、`backend/src/main/java/com/kaoyan/ai/infrastructure/search/ElasticsearchProperties.java:27`、`backend/src/main/java/com/kaoyan/ai/service/program/ProgramSearchOutboxWorker.java:29`。

YAML 和 worker 条件使用 `app.elasticsearch.sync.enabled`，配置类却使用平级 `syncEnabled`、`syncBatchSize`、`syncIntervalMs`，没有嵌套 sync 对象。worker 实例创建条件与 relay 内部开关不是同一绑定路径。

使用 Spring Boot Binder 绑定同样层级的属性，明确设置 enabled=true、sync.enabled=true、sync.batch-size=7，实际结果：

```text
BIND enabled=true syncEnabled=false batchSize=200
```

因此按报告的嵌套配置，relay 的内部判断仍可能直接返回，事件留在 outbox 而不更新 ES。现有 worker 测试手动调用 setSyncEnabled(true)，绕过了真实绑定，不能证明报告启动方式正确。

整改：统一为嵌套 Sync 配置或统一平级路径；用真实 application.yml 和报告给出的环境变量启动上下文验证，再复测 SQL 新增/更新/删除到 ES 的全过程。若之前使用了额外覆盖项，必须写明，而不能把手工配置当作默认配置证明。

### 2. P1：重建锁没有固定数据库连接（代码确定，实际并发后果未做破坏性复测）

位置：`ProgramSearchRebuildService.java:61`、`:118`。

GET_LOCK 与 RELEASE_LOCK 分别通过独立 JdbcTemplate 调用执行；该方法没有固定同一 JDBC 连接。连接池并发时不能保证释放锁的连接就是加锁连接，还可能把持锁连接交给其他调用使用。finally 中 setMaintenance(0) 若抛错，释放锁步骤也不会执行。

MySQL 用户锁属于会话，只有获取锁的会话能正确释放；提交/回滚不会自动释放。参考：https://dev.mysql.com/doc/refman/8.0/en/locking-functions.html 。

整改：用专用连接覆盖加锁到释放的整个生命周期，检查释放结果，分层 finally 保证释放尝试；补两个实例并发重建、异常清理和进程中断后的恢复测试。maintenance 是持久化位，进程被杀后没有自动租约恢复，不能称作已具备完整恢复能力。

### 3. P1：重建失败清理不能确认索引确实由本次创建（代码风险）

位置：`ProgramSearchRebuildService.java:63`、`:69`、`:108`。

索引名只有秒级时间精度，createIndex 失败也会进入 deleteIndex(index)。若该名称原本存在，失败清理可能删除既有索引。另一个边界是别名切换在服务端成功，但响应超时：swapped 仍是 false，失败分支仍尝试删除该索引。

整改：采用不冲突名称，只有本次确认创建的索引才允许清理；别名切换结果不确定时先查明状态，禁止删除正在被别名引用的索引。用模拟网关复测“创建已存在”“切换已提交但客户端超时”。本次未在真实服务执行删除场景。

### 4. P2：不可用缓存被误当成可用缓存（已复现）

位置：`ProgramSearchService.java:94`。

ready() 失败时把 readyUntil 设为未来一秒，但下一次调用只要 now < readyUntil 就返回 true。负缓存没有保存“不可用”状态。

隔离验证：网关 ready() 固定返回 false，search() 为可观察的 mock，连续两次搜索结果为：

```text
READY request=1 outcome=503
READY request=2 outcome=SUCCESS
READY checks=1
```

这证明第二次请求绕过了依赖检查，不代表真实断网一定返回成功：真实网络调用仍可能抛错并变成 503。应分别缓存状态和过期时间，增加连续失败请求与恢复测试。

### 5. P2：部分查询行为与原计划不一致

- `ElasticsearchHttpGateway.java:276` 将 school/major wildcard 设为 case_insensitive=true；原 SQL 使用 CAST AS BINARY，H2 使用 String.contains，均区分大小写。涉及英文学校或专业名称时结果可能不一致，应保持同义或明确变更契约。
- programCode 已提取并建为 keyword，但 multi_match fields 不包含它，也没有独立代码匹配条件。第一期方案中“专业代码可检索”尚未落地。
- 搜索响应没有拒绝 timed_out、失败分片等部分成功结果，也没有完整校验 hits/total 结构。可能把不完整结果当作精确分页；应补响应验证和故障测试。

### 6. P2：契约和证据表述需要收敛

后端三份 JSON 哈希一致；实际桌面前端整份契约与后端不同，共 15 个路径内容不同。op019 的 keyword 名称和长度约束一致，其局部差异只是 schema.description，不能把这个文档差异描述为关键词功能故障；但也不能宣称两个项目整份契约已经完全一致。

报告声称同步、回滚、重建容错已实测；本次代码与绑定验证发现其默认配置存在反证。因此需要保存可复现的启动配置（脱敏）、命令和测试输出，更新报告中的完成状态。

## 测试覆盖评估

现有 10 个测试覆盖文档构造、服务参数和使用 H2/mock 的 worker，具备价值，但没有覆盖真实配置绑定、HTTP 网关异常响应、真实 MySQL 触发器、连接池下的重建锁、别名切换响应丢失、进程中断恢复。mock 测试通过不能代替这些验收项。

本次隔离验证文件位于未跟踪的 `.local-data/es-review/ReviewProbe.java`，使用现有测试 classpath 运行，未加入业务源码和正式测试套件。

## 建议交还 Harness 的顺序

1. 先修配置绑定，补真实启动配置测试，重新证明增量同步实际工作。
2. 修重建锁、索引归属与不确定切换结果的保护，补并发和中断恢复测试。
3. 修就绪缓存、原筛选大小写语义、专业代码检索和 ES 部分失败响应处理。
4. 核对契约差异，逐条归类全量测试失败，更新实施报告；不能直接把全部失败归为历史问题。
5. 再做应用登录后的查询联调、前端操作验收和真实 MySQL/ES 同步验收。

使用 JDK HttpClient 直连 ES REST 本身不构成不通过理由；内置 cjk、暂不做拼音同义词和高亮符合第一期取舍。当前核心问题是可靠性与验收证据，而不是缺少更多搜索增强功能。
