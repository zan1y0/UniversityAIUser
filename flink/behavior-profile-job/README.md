# 行为特征实时计算作业（Flink 1.20）

消费 RabbitMQ 队列 `kaoyan.behavior.flink`，按用户计算 7 天滑动特征，写入 `behavior_features`（`{userId}:realtime` 与 `{userId}:7d` 两行），供后端 `bhv010`–`bhv014` 查询。

## 1. 与后端的关系

- 后端 `bhv001` 只负责校验、去重、投递到交换机，返回 202；单用户限流 60 批/分钟、6000 事件/小时，采集开关关闭时返回 503。
- 交换机把每条事件扇出到两条队列：`kaoyan.behavior.events` 由后端消费者落库，`kaoyan.behavior.flink` 交给本作业，两者互不抢占。
- 后端默认 `app.analytics.feature.engine=local`，用 Spring 定时任务兜底；部署本作业后改为 `flink`，避免两边重复计算。
- 本作业一次窗口写两行快照：`realtime` 与 `7d`，指标和标签都由后端的 `BehaviorMetrics` 产出，与 `local` 引擎口径完全一致；因此切到 `flink` 后 7 天特征与 `bhv011` 标签不再缺失。
- 两边字段口径一致：`studyMinutes7d` 只统计 7 个学习页的 `page_leave.dwellMs`，前端 `usePageDwell` 上报的事件名也是 `page_leave`。

## 2. 依赖

- Flink 1.20
- RabbitMQ 3.13（`amqp-client` 5.21）
- MySQL 8（表由后端 Flyway `V22__behavior_tracking.sql` 创建）

## 3. 本地一键启动（推荐）

在仓库根目录执行，脚本会拉起 RabbitMQ 容器、构建作业、写后端开关并在本机 MiniCluster 里后台运行作业：

```powershell
.\scripts\start-analytics.ps1            # 首次启动（自动构建 + 启动）
.\scripts\start-analytics.ps1 -Rebuild   # 改过代码后重新构建并重启
.\scripts\start-analytics.ps1 -Stop      # 停止作业与 RabbitMQ
```

脚本做的事：`docker compose -f deploy/analytics-compose.yml up -d` → 等 5672 就绪 →
`mvn package` + 两次 `dependency:copy-dependencies`（provided 与 runtime 各一次）→
写 `.local-data/analytics-local.properties`（`rabbit.enabled=true`、`feature.engine=flink`）→
`java -cp target/classes;target/lib/* com.kaoyan.ai.flink.BehaviorProfileJob`，日志在 `.local-data/analytics-flink.log`。

配套说明：

- 拉镜像失败（Docker Hub 直连超时）时，先用镜像站拉取再改标签：
  `docker pull docker.m.daocloud.io/library/rabbitmq:3.13-management`，再 `docker tag docker.m.daocloud.io/library/rabbitmq:3.13-management rabbitmq:3.13-management`。
- 作业读写的是 **MySQL**。后端用 `local`（H2 文件库）启动时和作业不是同一个库，链路不成立，必须用 `mysql` profile 启动后端。
- 本机只有 JDK 21 时脚本会告警并回退；Flink 1.20 官方支持 17，21 属未验证组合。

## 4. 历史回灌

RabbitMQ 没有位点回放，重算历史窗口只能从明细表重投：

```powershell
.\scripts\replay-behavior.ps1 -SinceDays 7          # 最近 7 天全部事件
.\scripts\replay-behavior.ps1 -Owner <uuid> -Limit 500
.\scripts\replay-behavior.ps1 -DryRun               # 只统计可回灌条数
```

回灌会同时进入落库队列与 Flink 队列：落库队列按 `(owner_id, eventId)` 去重后 ack，重复回灌不会产生重复明细。

## 5. 打包与集群提交

```bash
cd flink/behavior-profile-job
mvn -DskipTests package
flink run -c com.kaoyan.ai.flink.BehaviorProfileJob target/behavior-profile-job-1.0.0.jar
```

产物：`target/behavior-profile-job-1.0.0.jar`。集群模式下 `flink-streaming-java`、`flink-clients` 由 Flink 提供，作业自己声明交换机、两条队列、DLX 与绑定（参数与后端一致），可先于后端启动。

环境变量：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `RABBITMQ_HOST` | `127.0.0.1` | RabbitMQ 地址 |
| `RABBITMQ_PORT` | `5672` | AMQP 端口 |
| `RABBITMQ_USERNAME` | `guest` | 账号 |
| `RABBITMQ_PASSWORD` | `guest` | 口令 |
| `RABBITMQ_VHOST` | `/` | 虚拟主机 |
| `RABBITMQ_QUEUE` | `kaoyan.behavior.flink` | 行为事件队列 |
| `MYSQL_URL` | `jdbc:mysql://127.0.0.1:3306/kaoyan_ai?...` | 特征库 |
| `MYSQL_USER` | `dev01` | 数据库账号 |
| `MYSQL_PASSWORD` | `123456` | 数据库口令 |
| `WINDOW_MINUTES` | `10080` | 窗口长度（7 天） |
| `SLIDE_MINUTES` | `60` | 窗口步长，调试可改 1 |

## 6. 作业结构

```
RabbitSource（amqp-client 拉取，自动重连）
  → 水位线（按 occurredAt，容忍 5 秒乱序）
  → Parser（JSON → BehaviorEvent，解析失败丢弃，保留原始 JSON）
  → keyBy(userId)
  → SlidingEventTimeWindows(7d, 1h)
  → ProfileWindow（调用后端 BehaviorMetrics，输出 realtime 与 7d 两份快照）
  → JdbcSink（upsert behavior_features，id=userId:realtime / userId:7d）
```

## 7. 指标算法只有一份

`BehaviorMetrics` 不依赖 Spring，构建期由 `maven-antrun-plugin` 从后端
`../../src/main/java/com/kaoyan/ai/service/behavior/BehaviorMetrics.java` 复制到
`target/generated-sources/behavior` 再编译（`build-helper-maven-plugin` 追加源码目录）。
修改指标口径只需改后端那一份文件，重新 `mvn package` 即可同步，不会出现两套公式。

## 8. 说明与限制

- 窗口步长为 1 小时，作业运行 1 小时后才有第一个完整窗口结果；调试时可把步长改成 1 分钟。
- 画像标签与 7 天快照由本作业直接产出，不再依赖后端 `BehaviorFeatureAggregator`；后者只在 `engine=local` 时启用。
- 作业不写 `behavior_events` 明细，明细由后端消费者落库。
- 数据源用 autoAck，语义为至多一次：作业崩溃时在途消息可能丢，特征按窗口重算不会写出错误状态。要求严格不丢时应改为手动确认并在 checkpoint 完成后 ack。
- Checkpoint 60 秒、EXACTLY_ONCE，但 RabbitMQ 侧没有位点托管，恢复后从头消费队列剩余消息，重复消息靠 `behavior_features` 主键 upsert 幂等。

