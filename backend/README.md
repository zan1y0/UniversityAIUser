# 后端目录与运行说明

后端使用 Java 17、Spring Boot 3 和 MyBatis。保持单 Maven 模块，按技术分层，在各层内按业务分包。

| 包 | 职责 |
| --- | --- |
| `controller.<业务>` | HTTP 与 STOMP 接入，不直接调用数据访问层 |
| `service.<业务>` / `impl` | 业务服务接口与实现、业务事务 |
| `manager.<业务>` | 可复用业务能力、外部网关封装 |
| `mapper.<业务>` | MyBatis 数据访问接口 |
| `repository.<业务>` | 有实际封装价值的数据访问组合 |
| `model.<业务>` | 数据记录、查询条件、DTO、BO 等类型 |
| `converter.<业务>` | 纯对象和协议数据转换 |
| `web` / `security` | 契约校验、异常处理、认证授权接入 |
| `infrastructure` | 缓存、消息、搜索、模型和文件存储实现 |
| `config` / `task` / `common` | 应用装配、定时入口、共享基础类型 |

Mapper 接口统一标注 `@Mapper`，XML 位于 `src/main/resources/mapper/<业务>/`。XML 的 namespace 与接口全限定名一致；Java 包或类名变化时，还要检查结果映射、跨 namespace 引用及缓存预热的 statement ID。

历史 Java Flyway 迁移继续保留在 `persistence.migration`；SQL 迁移目录和历史脚本保持原样。

## 构建与验证

在 `backend` 目录执行：

```powershell
mvn -B -ntp clean verify
```

显式启用现有 MySQL 集成测试：

```powershell
mvn -B -ntp verify '-Dmysql.integration=true'
```

MySQL 连接信息通过既有 `.local-data/mysql-local.properties`、`.local-data/auth-local.properties` 或环境变量提供；不要把密码提交到仓库。条件式测试的跳过不代表对应外部服务已经验证。

## 启动

已有本地 MySQL 配置时：

```powershell
java -jar target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar --spring.profiles.active=mysql
```

使用独立 H2 本地模式时，先设置满足现有校验规则的 `LOCAL_STUDENT_PASSWORD`，再执行：

```powershell
java -jar target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

默认端口为 8080。可通过 `http://127.0.0.1:8080/api/v1/session/csrf` 检查 HTTP 服务，再验证登录及业务接口。Redis 和消息组件沿用既有配置及降级策略。

完整设计见 [包目录规划](../docs/后端包目录重构规划-MyBatis与阿里巴巴规范.md)，本轮结果见 [实施与验证记录](../docs/后端包目录整理实施与验证.md)。
