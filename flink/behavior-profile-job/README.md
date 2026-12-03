# 行为特征实时计算作业（Flink 1.20）

消费 RabbitMQ 队列 `kaoyan.behavior.flink`，按用户计算 7 天滑动特征，写入 `behavior_features`，供后端 `bhv010`–`bhv014` 查询。

## 1. 与后端的关系

- 后端 `bhv001` 只负责校验、去重、投递到交换机，返回 202。
- 交换机把每条事件扇出到两条队列：`kaoyan.behavior.events` 由后端消费者落库，`kaoyan.behavior.flink` 交给本作业，两者互不抢占。
- 后端默认 `app.analytics.feature.engine=local`，用 Spring 定时任务兜底；部署本作业后改为 `flink`，避免两边重复计算。
- 两边字段口径一致：`studyMinutes7d` 只统计 7 个学习页的 `page_leave.dwellMs`。

## 2. 依赖

- Flink 1.20
- RabbitMQ 3.13（`amqp-client` 5.21）
- MySQL 8（表由后端 Flyway `V22__behavior_tracking.sql` 创建）

## 3. 打包

```bash
cd flink/behavior-profile-job
mvn -DskipTests package
```

产物：`target/behavior-profile-job-1.0.0.jar`。

## 4. 提交

```bash
flink run \
  -c com.kaoyan.ai.flink.BehaviorProfileJob \
  target/behavior-profile-job-1.0.0.jar
```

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

## 5. 作业结构

```
RabbitSource（amqp-client 拉取，自动重连）
  → 水位线（按 occurredAt，容忍 5 秒乱序）
  → Parser（JSON → BehaviorEvent，解析失败丢弃）
  → keyBy(userId)
  → SlidingEventTimeWindows(7d, 1h)
  → ProfileWindow（指标计算，输出 realtime 快照）
  → JdbcSink（upsert behavior_features，id=userId:realtime）
```

## 6. 说明与限制

- 窗口步长为 1 小时，作业运行 1 小时后才有第一个 7 天窗口结果；调试时可把步长改成 1 分钟。
- 标签数组本作业输出为空，7 天画像标签由后端 `BehaviorFeatureAggregator` 或离线任务补齐。
- 作业不写 `behavior_events` 明细，明细由后端消费者落库。
- 数据源用 autoAck，语义为至多一次：作业崩溃时在途消息可能丢，特征按窗口重算不会写出错误状态。要求严格不丢时应改为手动确认并在 checkpoint 完成后 ack。
- Checkpoint 60 秒、EXACTLY_ONCE，但 RabbitMQ 侧没有位点托管，恢复后从头消费队列剩余消息，重复消息靠 `behavior_features` 主键 upsert 幂等。
