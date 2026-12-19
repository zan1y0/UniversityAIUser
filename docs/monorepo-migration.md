# Monorepo 迁移交付记录

日期：2026-12-11（Asia/Shanghai）。本次目标为工程目录与仓库整合，不修改业务接口或数据库结构。

## 后续更新：安全加固与契约 1.11.0（2026-12-19）

- 契约升级为 1.11.0-unified-contract：新增 `GET /api/v1/security/handshake`（安全传输握手），共 172 条路径、189 个操作、422 个 schema；四份 JSON 副本与前端生成文件逐字一致。
- 安全加固实现与配置见根目录 `SECURITY.md`，接口说明见 `docs/api.md`，验证结果见 `docs/verification-summary.json`。

## 后续修复：接口契约与回归测试（2026-12-11）

本节为最新状态；后续各节保留首次目录迁移时的历史结果。

- 补齐 H2 V28 教学任务内容/附件迁移，对应 MySQL 已有的 V24；没有改写旧迁移或对现有 MySQL 库执行 DDL。
- 根契约统一为 1.10.0-unified-contract，173 个接口、1603 个示例校验通过；前后端副本和生成类型一致。解决推荐查询与附件下载的 op144 冲突，附件改用 op907，HTTP 路径不变。
- 补齐行为、推荐、题目偏好及作答元数据定义，明确推荐响应的字段与类型；可选作答 ID 缺省时返回 null。
- 认证浏览器测试使用当前居中布局，并严格检查 URL pathname，避免把 login?redirect=/dashboard 当作已进入工作台而过早刷新。
- 新增推荐、开始练习、行为回执和偏好用户隔离回归；问答取消测试显式校验 Worker 并发更新时的版本冲突，保留乐观锁行为。
- JDK 17 下完整 mvn verify 成功：179 项，145 通过、0 失败、34 项依条件跳过。原 8 项后端失败全部通过。
- 前端 58 项单元测试、类型检查和生产构建通过；桌面/手机 6 项认证浏览器测试在开发与生产预览两种模式均通过，原 4 项失败全部通过。
- CI 新增契约校验及桌面/手机认证回归；无外部中间件的普通回归显式关闭 Kafka、MQ、Redis。真实中间件集成测试仍按其启用条件单独运行。

### 闭环复核（第二轮，2026-12-11 晚）

- 后端全量回归：`mvn -B -ntp test` 0 失败；本轮修复后为 181 项（含新增的推荐练习空 knowledgeId 回归用例），39 项依条件跳过（此前正文中的 179/145、180/34 为更早轮次的历史数字，跳过数随本机外部依赖可用性浮动）。
- 修复 MQ 降频兜底逻辑：`app.mq.enabled=true` 但 broker 未启动时，JobWorker 仍保持 500ms 数据库轮询，不再让异步任务停在 queued；消费者真正连上 broker 后才降到 30 秒安全扫描。
- 补齐契约 `op014` 的会话记忆：按 `contextId` 读取并回填历史、落库 `avatar_interactions`；修复方案中的部分评分失败保留 `failed_retryable` 与客观分。
- 一致性修复：计划调整保留已完成任务与每日上限对齐、计时停止清理、SCHEDULE 拒绝过去时间、已读幂等、榜单提交时间、院校分页、客户端日期统一 Asia/Shanghai，头像静态资源改为可配置绝对地址。
- 浏览器端：删除已不代表现网 UI 的 `contract.spec.ts` 与无入口组件；新增 `modules.spec.ts` 覆盖 13 个真实模块页；全量 e2e 在桌面/手机双视口执行。
- 文档中的部署命令与脚本路径已统一到仓库内 `deploy/scripts` 和 `frontend/`，不再指向桌面临时副本。

最新机器可读结果见 verification-summary.json；本机原始日志保留在 .local-data/contract-fix-20261211/。本次浏览器回归使用认证接口请求桩，不代表真实 SMTP 邮件已验收。

## 重构前问题

1. 后端 src、pom、Dockerfile 和后端工具混在根目录，前后端归属不清。
2. Git 跟踪的 frontend 与桌面实际开发副本不同；桌面副本没有 .git。经用户确认采用桌面版本。
3. 数据资料分散在 database、db/import、根目录；后端 docs 包含重复类说明、过时 AI 任务书、计划和一次性验收结果，另有乱码命名的空文件。
4. CI、Docker、启动、契约检查与数据工具依赖旧目录；部分脚本硬编码开发者的工程绝对路径。
5. Git 忽略规则分散，Flink dependency-reduced-pom 构建产物曾被跟踪；Windows Nginx 静态目录也需更新。

## 安全备份

本机备份：`.local-data/monorepo-backup-20261211/`，被 Git 忽略。包含 backend-all.bundle、combined-all.bundle、双方工作树 ZIP、本机配置 ZIP、原始分支/远程/状态清单，以及迁移前测试产物 legacy-target。原桌面副本未改动；原根本机配置和 H2 文件仍保留，复制到 backend/.local-data 后供新工作目录使用。

备份可能含真实配置，只保留本机，未推送。原未跟踪 deliverables 中的两个交付文件移到 docs/deliverables，内容保留。

## 目录与文件调整

| 原路径 | 新路径/处理 |
| --- | --- |
| src、pom.xml、.mvn、Dockerfile、.dockerignore | backend/ 下同名路径 |
| 后端启动、测试、JWT 初始化、SMTP 脚本 | backend/scripts/ |
| deploy/maven-settings.xml | backend/deploy/maven-settings.xml |
| Nginx 管理、生产部署脚本 | deploy/scripts/ |
| db/import | database/import |
| database/create-database.mysql.sql | database/mysql/create-database.sql |
| database/pgvector | database/postgresql |
| drawio | docs/diagrams（生成脚本也修复相对路径） |
| deliverables | docs/deliverables |
| frontend | 用户确认的桌面快照；不复制依赖、构建产物、调试截图脚本和本地 IDE 配置 |
| frontend/.gitignore | 合并到根规则并移除 |
| Flink dependency-reduced-pom.xml | 移除并忽略构建产物 |
| 重复及过时文档 | 删除 31 个文件，逐项见 removed-documents.txt；原文均在备份和历史中 |

根 README、api.md、architecture.md、database.md 重写为维护入口。保留专题运维、业务接口、数据库模型、最终交付文档与 ES 已知缺陷评估。完整 Git 移动/修改清单见 file-changes.tsv，完整跟踪文件树见 project-tree.txt。

配置修复包括 CI backend 工作目录及 Maven 缓存键、生产 Compose backend 构建上下文、契约检查器 classpath 路径、数据库数据源和导入工具路径、部署脚本根目录深度、Nginx Windows 静态目录、根忽略规则与前端 LF 文本换行。本机 IDEA Maven 链接也改为 backend/pom.xml，IDE 配置不入库。

Java 保留 api/service/persistence/infrastructure/common/task 的已有分层；不机械创建空 dto/vo/config/util 目录。前端保留 views/components/api/router/stores/composables/domain。Flyway 留在 backend classpath，Nginx 模板留在 frontend/deploy，确保独立构建。Flink 的现有独立 Maven 工程和编排路径保留。

## Git 历史保留

后端起点为 ZYH 的 a10d947，已包含远程 main 的 8c86552。先 fetch 最新后端远程，再将原前端仓库所有远程分支取入 frontend-history/*。原前端 main/YC 为 c4162c6、ZYF 为 415d4fe、codex/project-sync-20261201 为 e8903f1；通过无 squash、无 rebase 的 ours 历史合并把这些 tip 纳入祖先图，随后单独提交用户选定的桌面工作树与目录迁移。

ours 合并只用于保留原始提交图，不声称自动合并了各分支不同的业务实现。前端原提交仍使用原根路径，可通过原提交 SHA 查询；新树统一位于 frontend。后端其他协作者分支保持原状，不把它们的额外业务改动混入本次重构。

整合在 codex/monorepo-20261211 完成，main 只做快进更新；不强推、不删除原仓库、不改写提交。根目录仅一个 .git，前端不是 submodule。

## 验证

| 验证 | 结果 |
| --- | --- |
| npm ci | 成功，使用原 package-lock 锁定依赖 |
| 前端单元测试 | 10 个文件、58 项通过 |
| 前端类型检查、生产构建 | 成功；有大于 500 kB chunk 的体积提示 |
| 后端编译和 JAR 打包 | mvn -DskipTests package 成功；不等同于测试全部通过 |
| 迁移前完整后端测试 | 178 项，120 通过、19 失败、39 跳过 |
| 迁移后完整后端 verify | 178 项，131 通过、8 失败、39 跳过；因此 verify 未通过 |
| 真实 MySQL 持久化 | 已有事务回滚测试 2 项通过，连接 kaoyan_ai / MySQL 8.0.46；不执行 Flyway |
| 后端独立启动 | 18080 端口，独立内存 H2，23 个迁移应用成功，Tomcat 启动成功 |
| Redis | 启动探测 PING/PONG、读写校验通过 |
| 前端独立启动 | Vite 15173 端口启动成功 |
| 真实前后端代理 | 通过 Vite 请求 CSRF 返回 200，未登录 auth/me 返回 401 |
| 页面冒烟 | Edge 桌面 1440x900、手机 390x844 登录页面正常，无 JS 异常、无横向溢出 |
| 原认证浏览器回归 | 6 项中 2 通过、4 失败；旧 URL 断言不接受 redirect 参数、旧退出按钮定位与桌面快照不匹配 |
| Compose | 开发、生产、学习推荐三份 config --quiet 通过；生产使用验证占位环境变量 |
| 脚本静态检查 | 44 个 Python 文件语法通过；全部 PowerShell 脚本解析通过 |
| 源码保真 | 后端 src 下 285 个源文件/资源与迁移前 ZIP 按字节一致（包含 Flyway） |

后端迁移前后运行环境有差异：迁移后全量测试关闭未启动的 Kafka/MQ，减少等待；不能把失败数量下降解释为业务修复。迁移后的 8 个失败用例名称全部出现在迁移前报告中，没有新增失败名称；完整对比留在本机 test-comparison.json。

后端仍失败的用例：

- `com.kaoyan.ai.AuthIntegrationTests.controllerRoutesMatchPublishedContract`
- `com.kaoyan.ai.BackendContractTests.practiceGradingWrongItemsAndIdempotency`
- `com.kaoyan.ai.MessagingIntegrationTests.completionAndCancellationAlsoNotifyOtherParty`
- `com.kaoyan.ai.MessagingIntegrationTests.teachingNoticesCoverAssignmentSubmissionAndGradingWithoutFriendship`
- `com.kaoyan.ai.RbacIntegrationTests.publishesOneTaskAcrossClassesAndRestrictsAttachmentDownloads`
- `com.kaoyan.ai.RbacIntegrationTests.ownershipAndConsentPreventCrossUserAccessAndWrites`
- `com.kaoyan.ai.RbacIntegrationTests.classCodeEnrollmentAssignmentSubmissionAndGrading`
- `com.kaoyan.ai.RbacIntegrationTests.guidanceTaskAndStudentCompletionRoundTrip`

已确认既有契约遗漏 12 个实现路由，以及练习作答响应 recommendationId 不被旧契约接受；教学/消息相关用例也有原有 500 错误。本次未通过篡改契约或业务实现来掩盖失败。前端旧认证用例不能作为完整真实邮箱注册/登录验收。

首次前端构建遇到本机 TEMP 文件权限问题，改用被忽略的 frontend/.work/build-temp 后构建成功。首次沙箱 npm 网络受限，正常网络安装后成功。

## 尚未验证与风险

- Docker Desktop Linux 引擎未启动，无法构建/运行容器；RabbitMQ、Kafka/Flink、ES 端口未运行，未执行这些服务的端到端业务验收。PostgreSQL/pgvector 也未执行验证。
- MySQL 已验证连接与事务回滚持久化，不对现有业务库执行启动迁移、历史修复或种子写入；实际 MySQL profile 完整启动仍待目标数据库迁移核验。
- 根契约、桌面前端契约、后端实现原本存在漂移；本文件第 5 节记录的「完整 CI 会因既有后端测试失败而变红」已在 2026-12-11 晚的第二轮复核中修复，当前后端全量 0 失败。
- 真实 SMTP 邮件、AI 模型与完整业务链路未做端到端验收。
- database/model 和 docs/diagrams 是保留的设计资料，不是实时生成的生产结构或页面快照。
- tools/import_practice_2027.py 的 SOURCE_DOCX 是历史题目来源元数据，保留原值；不用于读取迁移后的源文件。JDK 与字体的 Windows 安装路径是平台工具候选路径，不是工程位置依赖。

## GitHub 交付

重构提交 c106c974d47e63e437b6d7810b8a45d252c54b25 已正常推送到 UniversityAIUser 的 main 与 codex/monorepo-20261211。远程 ls-remote 已确认两个分支指向该提交；main 从 8c86552 快进更新。工作区干净，未强推，原远程仓库与其他分支均保留。随后追加本交付结果文档提交。推送原始输出保留在本机 .local-data/monorepo-backup-20261211/push-result.txt。
