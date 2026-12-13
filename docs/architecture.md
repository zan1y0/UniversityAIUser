# 系统架构

Vue 前端通过 Vite 代理或生产 Nginx 访问 Spring Boot 的 `/api/v1`。Vue Router 管理页面，Pinia 管理共享状态，API 放在 `frontend/src/api/`，页面、组件、组合函数与领域计算分别放在 `views/`、`components/`、`composables/`、`domain/`。保留实际职责，不创建空的 utils 或 assets 目录。

后端基础包为 `com.kaoyan.ai`，保留已有分层：

| 包 | 职责 |
| --- | --- |
| `api/controller`、`api/contract` | 请求入口、输入输出契约 |
| `api/security`、`api/advice` | 认证授权、CSRF、异常响应 |
| `service/<业务域>` | 认证、练习、教学、消息与推荐等业务 |
| `persistence/mapper`、`entity`、`repository`、`mybatis` | 数据映射、实体、仓储及 MyBatis 配置 |
| `persistence/migration` | Java 数据迁移 |
| `infrastructure/realtime` | WebSocket/STOMP 站内消息通道：握手认证、订阅授权、提交后推送与在线状态 |
| `infrastructure/*` | 模型、缓存、消息、搜索及存储适配 |
| `common`、`task` | 公共类型和任务调度 |

DTO/VO 和配置按现有契约、领域和基础设施组织，不进行大规模包重命名。此次未修改 Java 业务源文件或 Flyway SQL。

MySQL/H2 保存业务状态，Redis 提供缓存；RabbitMQ 提供任务唤醒及事件广播，任务状态保存在数据库并支持轮询兜底。学习推荐使用事务 outbox、Kafka 与 Flink；行为画像作业保留在 `flink/behavior-profile-job/`。Elasticsearch 为已有院校检索适配，已知缺陷见 [独立评估](Elasticsearch独立评估.md)。PostgreSQL/pgvector 保留验证脚本，不代表已经成为业务数据库依赖。

前端产生 dist，后端产生可执行 JAR，Flink 作业独立产生 JAR。根目录统一维护 Git、CI、契约、数据资料和部署编排。敏感配置来自进程环境或被忽略的本机文件。
