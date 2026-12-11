# 本机 Redis 连接说明

2026-11-25 更新：Redis 缓存默认开启，查询缓存统一接入 MyBatis；已验证真实缓存、事务失效、预热及持有者租约。

## 连接参数

- 地址：127.0.0.1:6379（只监听本机回环地址）
- Windows 服务名：`Redis`，安装目录 `D:\Redis`
- 版本：8.10.3（standalone）
- 认证：已开启 `requirepass`，密码保存在被 Git 忽略的 `.local-data/redis-local.properties`，本文不记录
- 配置要点（`D:\Redis\redis.conf`）：`bind 127.0.0.1 -::1`、`protected-mode yes`、`daemonize no`、`appendonly no`

## 项目中的配置

1. `pom.xml` 引入 `spring-boot-starter-data-redis`。
2. `application.yml` 的 `spring.data.redis` 读取 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` 和 `REDIS_DATABASE`（兼容 `REDIS_DB`）。`REDIS_CONNECT_TIMEOUT` 和 `REDIS_TIMEOUT` 默认均为 800 ms。
3. `application.yml` 对所有 profile 通过 `spring.config.import` 读取 `.local-data/redis-local.properties`，该文件已被 `.gitignore` 忽略。
4. `infrastructure.cache.RedisCache` 提供前缀化键、写入带过期时间、读取、删除和 PING。
5. `APP_REDIS_CACHE_ENABLED` 现在默认 `true`；本机 `.local-data/cache-local.properties` 已显式设置 `app.cache.redis-enabled=true`。不需要每次运行手动打开。启动连通性检查会写入、读取和删除专用探测键。
6. 连通性检查使用 `kaoyan-ai:` 前缀，可通过 `REDIS_KEY_PREFIX` 修改。统一查询缓存使用 `kaoyan:query:v2:<数据库连接摘要>:<版本>:<SQL及参数摘要>`，不同数据库与查询参数相互隔离。旧 `kaoyan:v1:` 缓存不再读取，等待自然过期，无需清空其他应用的数据。

Redis 负责业务读缓存，数据库仍是业务数据源。用户业务查询的缓存键包含实际 SQL 的归属参数；登录凭证、密码、Cookie、JWT、权限验证和加锁读取绕过结果缓存。用户业务结果可能包含个人资料、消息正文，因此 Redis 应继续保持本机访问与认证保护。Redis 数据丢失不删除数据库业务数据。

## 已验证

- TCP 连接 127.0.0.1:6379 成功，`AUTH` 返回 `+OK`，`PING` 返回 `+PONG`。
- `RedisCacheTests` 在本机 Redis 运行时执行真实写入、读取、删除；Redis 未启动时该用例跳过，不阻塞其他测试。
- 应用启动日志出现 `Redis 连接成功：127.0.0.1:6379，PING=PONG，读写校验通过`，说明连接、认证和读写都正常。

## 手动检查

```powershell
# 服务状态
Get-Service Redis

# 需要密码；也可用任意 Redis 客户端连接 127.0.0.1:6379
D:\Redis\redis-cli.exe -a <密码> ping
```

## 注意

- 本机 Redis 只用密码和回环地址保护，不要改成监听 `0.0.0.0` 或暴露到公网。
- Docker Compose 中的 `redis` 服务当前没有密码；改用该容器时把 `REDIS_PASSWORD` 留空，否则认证会失败。
- 密码只放在本机 `.local-data/redis-local.properties`，不要提交到 GitHub，也不要写进运行配置和文档。


## 统一查询缓存的范围与一致性

- 所有普通 Mapper 业务查询通过 `QueryCacheInterceptor`，包括院校分页筛选、目录、学习记录、消息列表和教学记录；采用 POST 的院校推荐、比较接口也可缓存读取。
- 缓存未命中时查询数据库并回填，默认 TTL 为 1800 秒；Redis 故障时降级查库，30 秒后再尝试。本实例发现 Redis 故障后，恢复时先更换查询缓存版本。
- Mapper 业务写入提交后统一更换缓存版本；事务回滚不使未提交数据进入缓存。查询事务固定初始缓存版本，写事务的校验和读取自身修改均直接访问数据库。
- 认证身份、角色权限、凭证、幂等、行锁、任务状态和 outbox 调度不缓存结果。这些查询负责实时撤权、并发控制及可靠执行，不能用过期数据替代数据库判定；返回含密码字段的账号实体也不缓存。
- 会话续活、任务运行状态及 outbox 维护不会清空全部业务查询缓存。通过应用外部脚本直接修改数据库不经过 Mapper 失效通知，需等待 TTL 或主动更换查询缓存版本。
- 写入失效目前采用整个数据库命名空间版本切换，优先保证覆盖范围；高写入量场景下可进一步细分表级版本，减少无关缓存的失效。

## 预热与锁

应用就绪后预热公开目录；每分钟检查一次失败重试，成功后每 15 分钟再次预热。预热直接回源，使用与普通 Mapper 查询完全相同的缓存键，并通过 Pipeline 批量写入。

每次加锁生成 UUID 持有者令牌，默认租期 30 秒，每 10 秒续期。续期与释放使用 Lua 比较持有者后执行 `PEXPIRE` / `DEL`，失去锁后停止后续预热。锁按数据库命名空间隔离，进程退出后依靠 TTL 自动释放。

## 以后如何运行

1. 确认 Redis 服务已运行。如服务停止，在管理员 PowerShell 执行 `Start-Service Redis`。
2. 使用 IDEA 原有后端运行配置启动项目。默认缓存开关已开启，本机密码继续由被忽略的 `.local-data/redis-local.properties` 读取。
3. 观察启动日志中的 `Redis 连接成功` 和 `缓存预热完成`。Redis 晚于后端启动时，预热会自动重试。
4. 如其他电脑需要显式开启，在启动进程环境中设置 `APP_REDIS_CACHE_ENABLED=true`；设置 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` 和 `REDIS_DATABASE` 后重启后端。Spring Boot 不会自动加载普通 `.env` 文件，`.env.example` 只是配置模板。

## RabbitMQ 补齐

- 任务事务提交后发布；开启 correlated publisher confirms、mandatory returns，发布失败、退回或超时记录告警，并保留数据库扫描兜底。
- 消费者同步等待任务执行和结果事务结束再返回，由容器自动 ACK；业务异常传播给容器，按配置重试三次后进入持久化死信队列。数据库扫描与 MQ 执行共用去重与两个并发执行名额。
- 每个实例使用独立匿名、独占、自动删除的广播队列，消除共用队列的竞争消费；掉线期间的业务事件仍通过数据库 outbox 补推。
- 事件广播在事务提交后执行；用户消息及教学通知的数据库变更也接入广播，消息中心保留 2 秒轮询兜底。
- 本机 `.local-data/mq-local.properties` 已开启 `app.mq.enabled=true`；Docker Desktop 启动后，原有 `rabbitmq` 容器已运行于 5672。以后运行时需保持 Docker 与该容器运行；若容器停止可执行 `docker start rabbitmq`，默认连接 `127.0.0.1:5672`。其他环境设置 `APP_MQ_ENABLED=true`，并提供 `RABBITMQ_HOST/PORT/USERNAME/PASSWORD/VHOST`。
- 本次真实 MQ 测试使用独立 Docker 容器和 `127.0.0.1:25672`，不修改项目 5672 端口的 broker 配置。测试容器完成后删除，不能把测试通过理解为正式 broker 已常驻运行。
- 发布失败的即时通知依靠数据库扫描兜底，不宣称消息恰好执行一次。若进程在任务已标记 running 后崩溃，未确认消息会重投，无法继续执行的消息进入死信队列，需排查任务状态后恢复；本次没有引入跨进程任务执行租约。

## 前端防抖与提交保护

实际前端已并入仓库 `frontend/`（历史记录中的桌面前端 `C:/Users/jack/Desktop/UniversityAIUserPage` 不再使用）。

- `v-debounce` 在卸载与等待时间改变时取消已排队回调。
- 院校筛选和好友搜索在停止输入 400ms 后执行；旧搜索响应不能覆盖最新条件的结果，院校查询按钮实际使用 `v-debounce`。
- 请求层合并进行中的相同业务请求，完成后立即清理；带独立取消信号或 FormData 的请求不合并，避免共享取消与文件流。
- 真实模考和通用接口页面均采用按题合并、串行写入的答案队列；交卷前等待全部保存成功，失败保留答案用于重试并阻止交卷。题目答案从版本 0 开始，保存后刷新会话版本。
- 开始考试、交卷有点击闸门与 pending/busy 保护，页面卸载取消排队任务及请求。

## 本次验证

2026-11-25：真实 Redis 验证包含缓存命中、用户隔离、提交失效、回滚不污染、预热键匹配、持有者解锁与续期；真实 RabbitMQ 验证包含消息生产消费、三次重试后死信、实例广播、发布确认与退回、提交与回滚时机。前端执行类型检查、单元测试和生产构建，共通过后端 72 项测试（包含 5 项真实 RabbitMQ 专项验证）、前端 42 项单元测试；类型检查与生产构建通过。

参考：[Redis 分布式锁文档](https://redis.io/docs/latest/manual/patterns/distributed-locks/)、[Spring AMQP 发布确认与退回](https://docs.spring.io/spring-amqp/reference/amqp/template.html)。
