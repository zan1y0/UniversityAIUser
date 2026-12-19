# 实时练习推荐开发与验收

2026-12-08 更新（历史记录，2026-12-11 复核时前端已并入仓库 `frontend/`，下文桌面目录与命令仅保留当时的验收过程）。原始开发环境：后端目录为 `D:\STUDY\UniversityAIUser`，当时本机前端目录为 `C:\Users\jack\Desktop\UniversityAIUserPage`。仓库已有未提交改动，本次沿用这些实现并补齐页面、状态隔离、去重和恢复逻辑。

## 真实入口与数据

| 功能 | 关键文件 |
| --- | --- |
| 公共课、专业课 | 前端 `src/views/PublicCoursesLiveView.vue`、`ProfessionalCoursesLiveView.vue` |
| 普通练习、错题重练 | 前端 `PracticeLiveView.vue`、`WrongBookView.vue` |
| 题目与推荐展示 | 前端 `components/PracticeRecommendations.vue`、`QuestionActions.vue` |
| 统一采集与有效计时 | 前端 `domain/learning-behavior.ts`、`main.ts` |
| 登录与 CSRF | 前端 `api/client.ts`、`api/backend.ts`，后端 `SessionFilter`、`SessionService`、`SecurityConfiguration` |
| 创建会话、判题、入错题本、重练 | 后端 `api/controller/PracticeController.java`、`service/practice/PracticeService.java` |
| 题库与知识树 | `service/catalog/CatalogService.java` |
| 采集、点赞收藏 | `BehaviorController`、`BehaviorIngestService`、`QuestionInteractionController` |
| 事务与幂等 | `api/contract/ApiExecutor.java` |
| Kafka 投递与状态消费 | `infrastructure/learning/LearningEventOutbox.java`、`LearningKafkaConfig.java`、`RecommendationStateConsumer.java` |
| Flink 核心计算 | `flink/learning-recommendation-job/backend/src/main/java/com/kaoyan/ai/flink/RecommendationRules.java`、`LearningRecommendationJob.java` |
| 选题 | `service/practice/RecommendationService.java` |

公共课和专业课共用 `questions` 表，使用 `subjectId` 和来源元数据区分。记录主键、`question.id` 和 `question.versionId` 是不同概念。提交使用版本 ID，独立题目计数使用题目 ID。同一题的不同版本不会累计为不同题。`question.knowledgeId` 是现有单一主考点字段。此功能仅接受该 ID 在本科目知识树中存在且无子节点的题目。没有从标签名或题干推断主考点。

作答保存在 `attempts`，包含会话、版本、服务端判分、科目、知识点、题型、难度、来源、有效作答时间及独立性。错题存 `wrong_items`，公共课与专业课共用。正常提交和重练均走 `POST /practice/sessions/{id}/attempts`。主观题在现有评分调用成功后才保存作答和发送事件。模型评分失败时不会生成已判分事件。

本机数据库审计结果为 21 道题，数学 3、英语 3、政治 12、专业课 3。其中原种子 12 道，独立推荐演示数据 9 道。缺科目、可靠叶子、题型、可映射难度均为 0，重复题目 ID、版本 ID 均为 0。此结果对应本机开发库。外部题库导入后应重新审计。启动参数 `--app.learning.audit-output=.local-data/learning-metadata-audit.json` 可生成实际覆盖率报告。

## 依赖与固定版本

- JDK 17，下载自 [Temurin](https://adoptium.net/temurin/releases/?version=17)。本机 `C:\Program Files\Java\jdk-17`。
- Maven 3.9.x，下载自 [Apache Maven](https://maven.apache.org/download.cgi)。本机 `mvn.cmd` 已在 PATH。
- Node.js 至少 22.12.0，按前端 package.json，下载自 [Node.js](https://nodejs.org/)。
- [Docker Desktop](https://www.docker.com/products/docker-desktop/)，启用 Linux 容器。
- Spring Boot 沿用 3.3.5。Kafka 镜像固定 `apache/kafka:4.3.1`，Flink 镜像固定 `flink:1.20.0-scala_2.12-java17`，连接器固定 `3.4.0-1.20`。兼容范围见 [Flink 官方下载页](https://flink.apache.org/downloads/)。
- 运行 Python 验收脚本需 Python 3 和 `python -m pip install requests`。

## Windows PowerShell 启动

在后端根目录执行。启动脚本会构建 Flink 作业，并通过 Compose 启动或恢复学习推荐基础设施，最后等待推荐作业进入运行状态。

```powershell
Set-Location D:\STUDY\UniversityAIUser
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
java -version
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start-learning.ps1
docker compose -f docker-compose.learning.yml ps
```

`backend/scripts/start-mysql.ps1` 会先调用同一个脚本，因此 MySQL 模式直接启动后端也会拉起这套基础设施；不需要时加 `-SkipLearningInfra`。`scripts/start-learning.ps1 -SkipBuild` 可跳过作业构建。

Compose 创建 ZooKeeper、KRaft 单节点、两个 Topic、持久化 broker/checkpoint 卷，并通过 state-init 为 Flink 用户准备卷权限。Windows 后端连接 `127.0.0.1:19092`，容器内 Flink 连接 `kafka:9092`。

容器设置 `restart: unless-stopped`，Docker 重启或容器异常退出后自动拉起。Flink 使用 ZooKeeper 高可用保存作业图与 leader，JobManager/TaskManager 重启后作业自动恢复。`job-submit` 是一次性幂等服务：已有运行或恢复中的学习作业时跳过，作业缺失时自动提交，因此正常启动不再需要手动执行 `flink run`。

```powershell
docker exec kaoyan-learning-kafka-1 /opt/kafka/bin/kafka-configs.sh `
  --bootstrap-server kafka:9092 --entity-type topics --entity-name learning-behavior --describe
```

应看到 `cleanup.policy=delete`、`retention.ms=259200000`。Kafka 按日志段异步清理，超过 72 小时后消息仍可能短暂可见。答题历史、错题本、推荐等级和最新统计保存在数据库，独立于消息保留期。

作业参数支持 `--recent-count 5 --upgrade-count 3 --minimum-samples 3 --weak-rate 0.6`。Flink UI 为 [本机 18081](http://127.0.0.1:18081)。同一时间运行一份学习推荐作业。

MySQL 后端默认已开启学习推荐 Kafka（`app.learning.kafka.enabled`，可用 `APP_LEARNING_KAFKA_ENABLED=false` 显式关闭）。Kafka 暂时不可用时后端仍可启动，作答先写入 outbox，基础设施恢复后自动追赶。

另开 PowerShell，在后端根目录启动服务。

```powershell
Set-Location D:\STUDY\UniversityAIUser
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
$env:LOCAL_STUDENT_PASSWORD = 'Demo1234!'
$env:APP_LEARNING_KAFKA_ENABLED = 'true'
$env:APP_LEARNING_KAFKA_BOOTSTRAP = '127.0.0.1:19092'
mvn spring-boot:run '-Dspring-boot.run.profiles=local' `
  '-Dspring-boot.run.arguments=--app.learning.demo-run=demo1 --app.learning.audit-output=.local-data/learning-metadata-audit.json'
```

`local` 使用 H2 文件库。演示数据导入由 `app.seed-learning-recommendation` 控制。demo-run 仅在 local profile 创建独立学生 `learning-a-demo1@example.test` 和 `learning-b-demo1@example.test`，密码取上面的环境变量。同一 demo-run 重启保留历史，换成 demo2 可创建新演示学生。首次初始化还会沿用现有 student/student2 开发账号。

前端另开 PowerShell。

```powershell
Set-Location D:\STUDY\UniversityAIUser\frontend
npm ci
npm run dev -- --port 5173 --strictPort
```

打开 [本地页面](http://127.0.0.1:5173)。等待后端 Kafka 日志出现 `partitions assigned` 后开始演示。服务被强制结束后，旧消费者会话退出可能使启动重平衡多等一段时间。

## 页面演示

登录全新 demo-run 的学生 A，进入刷题与错题，选择政治、专项训练、叶子“社会存在和社会意识及其辩证关系”、中等，生成练习。

- 中等题“社会意识相对独立性最突出的表现是”正确项是“社会意识对社会存在具有能动的反作用”。选择其他项并提交。
- 提交后推荐先显示“正在更新推荐”，随后显示“刚才这类题答错，先练一道基础题”。每组至多 3 道，原题被排除。
- 点击“练习同类题”。三道基础题依次为“社会存在是指”选“社会物质生活条件”，“反作用从根本上取决于”选“它是否符合社会发展的客观规律”，“关系正确的是”选“社会存在决定社会意识”。每题独立提交，再点下一题。
- 第三题后页面显示“基础层已达标，已连续独立答对 3 道基础题，试试中等题”，候选变成中等。
- 中等候选不足 3 道时，相邻叶子的题单独带“相关练习”标签。同叶子不足时先放宽题型，理由明确说明。保持目标难度，实际数量可以少于 3。
- 学生 B 在另一个叶子“社会基本矛盾及其运动规律”答错中等题，得到该叶子基础题。两人状态隔离。
- 错题本选重练，继续沿用原提交、判题和同类推荐。手动移除错题后，Flink 重放只更新推荐统计，不修改错题本。

当前本机页面演示账号为 `learning-a-dec08@example.test`，已完成基础层升级，后续错题重练验收又触发基础补练。重新演示完整升级需使用新的 demo-run。

## 规则和采集口径

Flink 按学生、科目、叶子分区，近期统计取发生时间最近 5 条。题型有独立等级进度。每条新事实按发生时间和 attemptId 稳定排序重算，保留全部已处理标识，以支持重复投递、任意迟到和 checkpoint 恢复。数据库消费者使用 revision 防止旧快照覆盖新快照。

答错触发即时补练。持续薄弱要求近期至少 3 条且错误率至少 60%。跨知识点排序包含带样本量平滑的历史错误率 `(总错题数+1)/(总作答数+2)`。连续独立答对 3 道不同的当前等级同题型题才升级，答错或非独立作答打断连对，最高困难封顶。

独立性采用可配置的 30 分钟答案暴露冷却期 `app.learning.independence-cooldown-seconds=1800`。服务端检查既往提交及解析生成记录，客户端 viewedExplanation 还可进一步排除。连对集合内重复同题始终只计一个不同题目。

作答耗时只统计可见、聚焦、有活动的时间，30 秒无活动暂停。解析耗时单独记录。当前没有足够可信耗时基准，因此耗时只保留为行为证据，难度变化由服务端作答对错驱动。

前端白名单采集显式业务点击、IntersectionObserver 实际可见曝光、筛选生效、详情及解析有效停留、分享链接复制成功。点赞收藏以服务端成功变更生成新增或取消事件。前端批量队列按学生隔离，重试保持 eventId，受限存储时使用内存队列。服务端覆盖 userId，拒绝客户端伪造 answer_submit。

答题与 outbox 在 ApiExecutor 同一事务中保存，投递器在事务提交后重试发送，消息键为用户 ID。Kafka 离线时作答照常保存。Flink 输出先写状态 Topic，再由后端持久化。停止 Flink 后新作答保持 pending，前端约 10 秒有界等待后允许继续答题或手动刷新。

## 验收脚本与实测记录

在后端根目录执行，使用新 demo-run 账号。

```powershell
python tools/verify_learning.py --password 'Demo1234!' `
  --email-a learning-a-demo1@example.test --email-b learning-b-demo1@example.test
python tools/verify_learning_recovery.py --password 'Demo1234!'
```

第一份脚本会保存 `.local-data/learning-verification.json`，涵盖错中等到基础、三连对升级、学生隔离、同 attemptId 提交重试。第二份脚本使用原 student 开发账号，短暂停止本项目 Kafka 和 Flink，保存 `.local-data/learning-recovery-verification.json`。

2026-12-08 实测记录如下。

| 场景 | 观察结果 |
| --- | --- |
| 错中等→基础 | 接口通过，真实页面通过，首次接口端到端 621ms |
| 三道独立基础题→中等 | 接口和真实页面均通过，三次接口更新约 1065/1102/1058ms |
| 学生隔离 | A/B 不同知识点接口通过 |
| 重复事件 | Kafka 重复发送同一作答两次，总作答数保持 7→7 |
| Kafka 离线 | 提交成功且 pending，恢复后约 5748ms 追上 |
| Flink 停止与 checkpoint 恢复 | 停止时新作答 pending，从实际 checkpoint 恢复后约 7597ms 追上 |
| 空闲与后台 | 前端自动测试验证 30 秒后停止累计，后台停留不累计 |
| 候选不足、新用户、缺少标签 | 后端边界测试覆盖 |

一次真实链路的基础题第三次作答为 `478c2956-268f-4793-8900-f41f52c7d988`，下一组推荐为 `8ca7f515-9a0f-4a5b-9dc4-7bd473410f8a`。起始推荐组为 `238d6f7d-4d8d-421e-a156-93fa547464ae`。按该 ID 查询 recommendation_batches、behavior_events 和 attempts 的 JSON payload 可追踪曝光、点击、会话与作答；推荐响应含 stateVersion、flinkProcessedAt 和统计。

## 恢复与超过保留期重建

日常的容器重启、容器异常退出或 Docker 重启不需要人工操作，由 restart 策略和 Flink HA 自动恢复。升级作业或需要主动从某个 savepoint 恢复时，在后端根目录执行，替换实际 JobID 和返回路径：

```powershell
docker exec kaoyan-learning-jobmanager-1 flink list
docker exec kaoyan-learning-jobmanager-1 flink savepoint <JobID> file:///opt/flink/state/savepoints
docker exec kaoyan-learning-jobmanager-1 flink cancel <JobID>
$env:FLINK_LEARNING_SAVEPOINT = 'file:///opt/flink/state/savepoints/<SavepointDir>'
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start-learning.ps1 -SkipBuild
Remove-Item Env:FLINK_LEARNING_SAVEPOINT

docker exec kaoyan-learning-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh `
  --bootstrap-server kafka:9092 --topic learning-behavior --from-beginning --max-messages 5
```

`job-submit` 会在没有运行中作业时使用 `FLINK_LEARNING_SAVEPOINT` 提交，已有作业则跳过；恢复提交后应清除该环境变量，避免下次误用旧 savepoint。

停机超过 3 天后，保留 checkpoint 并将后端临时加 `--app.learning.replay=true` 重启。重建器从数据库 attempts 补齐待发送事件，并将已持久保存的 answer_submit outbox 标记为待发送，沿用原 attemptId 与发生时间。后续正常启动移除这个参数。Flink 去重后能恢复近期统计、错题信号及带独立性证据的等级进度。旧记录若没有独立性证据，保守地只计作答统计。已删除题目版本无法补齐可靠标签的历史记录会跳过。丢失 checkpoint 时需全量重放持久 outbox，并等待追上数据库当前 revision。原有交互事件如未永久保留，无法仅凭作答记录重建曝光与停留。

当前作业保留完整叶子作答事实用于确定性重算，状态随历史增长。大规模长期运行的性能与状态规模压测尚未进行。

## 迁移、回滚与测试

H2 增量为 V24 learning_recommendation 和 V25 question_preferences，MySQL 为 V25 learning_recommendation 和 V26 question_preferences。前序迁移保持原版本。新增 outbox、推荐状态、推荐批次和题目偏好表，原有题目 JSON 和作答字段向后兼容。

回滚优先停掉学习作业并设置 `APP_LEARNING_KAFKA_ENABLED=false`，部署之前的代码，保留新增表。若需要移除表，应先导出这些新增数据，再按对应数据库执行 DROP TABLE question_preferences、recommendation_batches、recommendation_state、learning_outbox，并同步回退对应 Flyway 版本记录。删除会丢失推荐与偏好历史，应在确认备份后由操作者执行。本次未执行数据删除。

在后端根目录运行。

```powershell
mvn '-Dapp.learning.kafka.enabled=false' '-Dapp.seed-learning-recommendation=false' `
  '-Dapp.mq.enabled=false' '-Dapp.cache.redis-enabled=false' test
mvn -f flink/learning-recommendation-job/pom.xml test
```

关闭测试进程的共享 RabbitMQ/Redis 是为了避免本机环境变量使不同测试数据库共用外部消息和缓存。前端根目录运行 `npm test` 和 `npm run build`。

MySQL 实库迁移、超过 72 小时真实停机、生产部署及大规模题库性能尚未实测。已有条件式 MySQL 测试会在未提供数据库时跳过。题库审计与主要联调使用 H2 本地开发库。

最终回归统计为后端 152 项，119 通过、33 条件式跳过、0 失败，Flink 14 项通过，前端 44 项通过，生产构建通过。最终补测还发现并修复了题目偏好连续更新时的版本号问题。

最终接口补测通过普通判题后的错题重练、推荐追赶，以及点赞收藏连续 8 次新增/取消。记录位于 `.local-data/learning-wrong-retry-verification.json`。
