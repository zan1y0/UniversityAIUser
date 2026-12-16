# 后端包目录重构规划：MyBatis 与阿里巴巴 Java 开发规范

规划日期：2026-12-14。范围：`backend` Java 后端及其资源、测试目录。

本文记录重构前的目标设计。2026-12-14 已按此设计实施包迁移及关键职责拆分，实际目录和验证结果见 [实施与验证记录](后端包目录整理实施与验证.md)。工作区原有修改已随对应类迁移保留。

## 1. 结论与规范边界

采用“技术分层、层内按业务划分”的单体结构，保留根包 `com.kaoyan.ai` 和现有 Spring Boot + MyBatis 技术栈。

- Web 层负责协议适配，Service 层负责业务规则与事务，Manager 层按需封装可复用能力，Mapper 层负责 SQL。
- 用 `model` 明确划分数据库对象、查询条件、业务对象和接口对象。
- 保留确有封装价值的 Repository；仅转发一次 Mapper 调用的包装不再新增。
- Redis、RabbitMQ、Kafka、Elasticsearch、模型 HTTP 调用等技术实现放入 `infrastructure`。
- 本阶段保留单 Maven 后端模块；`frontend`、`flink`、`model-serving`、`model-training` 维持独立工程边界。

阿里巴巴手册提供分层建议、命名规则和对象职责；MyBatis 提供 Mapper 注册、XML 映射与配置机制。二者都没有强制规定本项目必须采用下面这棵包目录树。`controller`、`manager`、`model.data` 等具体选择是本项目约定，不能当成框架硬性要求。

依据：[阿里巴巴应用分层](https://github.com/alibaba/p3c/blob/master/p3c-gitbook/工程结构/应用分层.md)、[阿里巴巴命名风格](https://github.com/alibaba/p3c/blob/master/p3c-gitbook/编程规约/命名风格.md)、[MyBatis Spring Boot 配置](https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/)、[MyBatis XML 映射](https://mybatis.org/mybatis-3/sqlmap-xml.html)。本文引用公开仓库的具体章节，不把这些章节称为最新版本全文。

## 2. 当前结构与需要解决的问题

当前主源码有 184 个 Java 文件，顶层为：

```text
com.kaoyan.ai
├── api/{advice,contract,controller,security}
├── common
├── infrastructure/{ai,bootstrap,cache,learning,mail,mq,realtime,search,storage,task}
├── persistence/{entity,mapper,migration,mybatis,repository}
├── service/{auth,catalog,program,practice,messaging,...}
└── task
```

重点并非缺少分层，而是边界不够一致：

| 当前情况 | 规划处理 |
| --- | --- |
| Controller 全部集中在 `api.controller` | 按业务再分包，HTTP 和 STOMP 入口共同归入接入层 |
| `persistence.entity` 同时包含账户记录、附件内容、投影和 `MessagingModels` | 按实际语义分别归入 DO、DTO、VO、查询投影；不批量机械改名 |
| `ProgramQueryRepository` 同时处理数据源差异、分页与 JSON 输出 | 保留数据源适配，业务默认条件移到 Service，响应组装移到 Converter |
| `PredictionResultRepository` 直接使用 `JdbcTemplate` | 归入数据访问边界；如统一为 MyBatis，另批实现并验证 SQL 行为 |
| `ChatMessagingController` 位于 `infrastructure.realtime` | 移到 `controller.messaging`，连接、握手、心跳实现仍在基础设施 |
| `ApiExecutor` 包含契约、身份、幂等、事务和分派 | 先保留执行语义，再逐步分离契约适配与业务编排 |
| `QueryCacheInterceptor` 硬编码完整 statement ID，并按类名排除缓存 | 包名、类名变更时同步修正并专门回归 |
| 部分 SQL 位于 Mapper 注解，其他 SQL 位于 XML | 新增复杂 SQL 优先 XML，已有注解 SQL 可继续使用 |

## 3. 目标包目录

下列目录按需创建；不为每个业务预建全部空包。

```text
backend/
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/kaoyan/ai/
    │   │   ├── KaoyanAiApplication.java
    │   │   ├── controller/                 # HTTP、STOMP 请求入口
    │   │   │   ├── auth/
    │   │   │   ├── catalog/
    │   │   │   ├── practice/
    │   │   │   ├── messaging/
    │   │   │   └── ...
    │   │   ├── service/                    # 对业务调用方暴露服务接口
    │   │   │   ├── catalog/
    │   │   │   │   ├── ProgramSearchService.java
    │   │   │   │   └── impl/ProgramSearchServiceImpl.java
    │   │   │   ├── auth/
    │   │   │   ├── practice/
    │   │   │   ├── messaging/
    │   │   │   └── ...
    │   │   ├── manager/                    # 可复用组合、缓存/外部能力封装
    │   │   │   ├── catalog/ProgramSearchManager.java
    │   │   │   ├── ai/
    │   │   │   └── ...
    │   │   ├── mapper/                     # MyBatis 接口，承担 DAO 职责
    │   │   │   ├── auth/
    │   │   │   ├── catalog/ProgramQueryMapper.java
    │   │   │   ├── messaging/MessagingMapper.java
    │   │   │   ├── record/AggregateMapper.java
    │   │   │   └── ...
    │   │   ├── repository/                 # 可选：有实际数据访问封装的仓储
    │   │   │   ├── catalog/ProgramQueryRepository.java
    │   │   │   ├── record/RecordRepository.java
    │   │   │   └── ...
    │   │   ├── model/                      # 按业务，再按对象职责
    │   │   │   ├── catalog/
    │   │   │   │   ├── data/ProgramDO.java
    │   │   │   │   ├── query/ProgramSearchQuery.java
    │   │   │   │   ├── dto/ProgramDTO.java
    │   │   │   │   ├── vo/ProgramVO.java
    │   │   │   │   └── bo/SchoolRecommendationBO.java
    │   │   │   ├── auth/
    │   │   │   └── ...
    │   │   ├── converter/                 # DO、DTO、VO 等对象转换
    │   │   │   └── catalog/ProgramConverter.java
    │   │   ├── web/                       # 接入层公共机制
    │   │   │   ├── advice/
    │   │   │   └── contract/
    │   │   ├── security/                  # Filter、CSRF、认证授权接入
    │   │   ├── config/                    # 应用级装配配置
    │   │   ├── task/                      # 定时入口，只调用业务服务
    │   │   │   ├── analytics/
    │   │   │   └── catalog/
    │   │   ├── infrastructure/            # 技术实现，按技术类型组织
    │   │   │   ├── mybatis/{config,interceptor,handler}/
    │   │   │   ├── cache/
    │   │   │   ├── messaging/{rabbit,kafka}/
    │   │   │   ├── realtime/
    │   │   │   ├── search/
    │   │   │   ├── ai/
    │   │   │   ├── mail/
    │   │   │   ├── storage/
    │   │   │   └── bootstrap/
    │   │   ├── common/                    # 无具体业务含义的共享类型
    │   │   │   ├── exception/
    │   │   │   ├── constant/
    │   │   │   ├── result/
    │   │   │   └── util/
    │   │   └── persistence/migration/     # 现有 Java Flyway 迁移暂保留原位
    │   └── resources/
    │       ├── application.yml
    │       ├── application-{local,dev,mysql,prod}.yml
    │       ├── mapper/
    │       │   ├── auth/
    │       │   ├── catalog/ProgramQueryMapper.xml
    │       │   ├── messaging/              # 仅 SQL 迁入 XML 时创建
    │       │   └── ...
    │       ├── db/{migration,demo}/
    │       ├── contract/
    │       └── static/
    └── test/
        ├── java/com/kaoyan/ai/             # 单元测试与被测包对应
        │   ├── service/catalog/
        │   ├── mapper/catalog/
        │   ├── infrastructure/
        │   └── integration/               # 跨层、契约、MySQL、WebSocket 测试
        └── resources/
```

`data` 是包名，`ProgramDO` 是类名。不能建立名为 `do` 的 Java 包，因为 `do` 是关键字。上面的 `ProgramDO` 等为目标示例，需按实际数据库结构定义，不代表当前已存在对应类或独立关系表字段。

通用响应对象仅在与现有接口契约兼容时使用；不能借目录调整强行给全部接口增加一层 `Result<T>`。

## 4. 业务子包划分

| 子包 | 负责范围 | 当前代码归属 |
| --- | --- | --- |
| `auth` | 登录、账号、令牌、角色权限 | `service.auth`、账号和认证 Mapper、Admin/Auth Controller |
| `profile` | 用户资料、头像 | `service.profile`、`service.avatar` |
| `catalog` | 院校专业、公共课、专业课、择校推荐、院校搜索 | `service.catalog`、`service.program`、School/PublicCourse/ProfessionalCourse Controller |
| `practice` | 题库、练习、错题、练习推荐 | `service.practice`、QuestionInteraction Controller |
| `exam` | 试卷与考试 | `service.exam` |
| `plan` | 学习计划 | `service.plan` |
| `study` | 学习模式、专注、监督、提醒 | `service.study` |
| `qa` | 智能问答 | `service.qa` |
| `interview` | 模拟面试 | `service.interview` |
| `messaging` | 好友、会话、聊天、站内通知 | `service.messaging`、Messaging Controller、聊天 STOMP 入口 |
| `teaching` | 班级、教学任务、提交、批阅 | `service.teaching` |
| `analytics` | 学习统计、行为采集与特征、推荐状态协调 | `service.analytics`、`service.behavior`、对应消息消费者 |
| `news` | 资讯 | `service.news` |
| `job` | 异步任务状态与执行 | `service.job` |
| `event` | 通用业务事件 | `service.event` |
| `support` | 支持类接口 | `SupportController`，实际操作按资源所属业务逐步归属 |
| `record` | 现有通用 JSON 记录存储 | `RecordRepository`、`AggregateMapper`；作为兼容数据访问能力保留 |

`record` 不是新的业务中心。新增业务优先使用有明确对象边界的数据访问接口；现有 JSON 存储是否改关系表，应单独设计数据库迁移，不在本次目录调整中混做。

## 5. 各层职责与依赖

主调用关系：

```text
Controller / Task / 消息消费入口
                 ↓
              Service
               ├──→ Mapper → 数据库
               ├──→ Repository → Mapper / JDBC → 数据库
               └──→ Manager → Repository / Mapper / 技术 Gateway
```

- Controller：路由、基础参数校验、身份上下文、响应适配；不写 SQL，不注入 Mapper/Repository。
- Service：业务校验、权限规则、业务编排、事务边界。对外业务服务定义接口，实现放 `impl`；内部算法、策略、转换器无需一律配接口。
- Manager：多个业务复用的数据组合、外部服务封装或缓存策略。简单 CRUD 可由 Service 直接调用 Mapper，不强制逐层透传。
- Mapper：持久化查询与写入、数据库层的条件和分页；MyBatis 创建代理，不编写 `MapperImpl`。
- Repository：复杂数据装配、通用记录存储、数据源兼容；不返回 HTTP 响应，不决定展示文案、业务推荐规则。
- Infrastructure：协议客户端、连接维护、中间件配置、存储实现；不放业务 Controller。
- Converter：纯对象映射，不查库，不决定事务或执行业务动作。
- Common：不可依赖 Controller、Service 或具体业务模型，避免变成杂物目录。

业务间复用通过服务接口或明确的事件协作；不跨业务调用另一个业务的 Controller，不依赖其 `service.impl`。消费入口可以调用 Service，但 Service 不反向依赖消费者；接口和事件类型应放在双方可依赖的业务服务/模型包中。

技术配置跟随所属技术，如 `infrastructure.search.ElasticsearchProperties`；只把跨技术的应用级装配放进顶层 `config`，避免两个配置中心。

## 6. 对象与命名约定

| 类型 | 放置位置 | 示例 | 用途 |
| --- | --- | --- | --- |
| DO | `model.<业务>.data` | `UserAccountDO` | 与实际表结构对应的数据对象 |
| Query | `model.<业务>.query` | `ProgramSearchQuery` | 类型明确的筛选、排序、分页条件 |
| DTO | `model.<业务>.dto` | `SendMessageDTO` | 服务之间传输数据；SQL 投影可设 `dto.projection` |
| BO | `model.<业务>.bo` | `SchoolRecommendationBO` | 业务计算与组合结果，按需使用 |
| VO | `model.<业务>.vo` | `ConversationVO` | 接口展示数据；此处扩展到前后端分离的 JSON 响应 |

请求对象可使用 `CreateXxxRequest` 等清晰名称，置于对应业务 `dto` 包。包名统一小写和单数，类名采用 UpperCamelCase，方法用 lowerCamelCase，常量用大写下划线；`DO/DTO/BO/VO` 保持大写后缀。

项目示例：查询单条 `getById`，列表 `listByQuery`，分页 `pageByQuery`，计数 `countByQuery`，新增 `insert`，修改 `updateById`，删除 `deleteById`。其中 `pageByQuery` 是本项目补充分页约定。

复杂查询使用 Query，不用 `Map<String,Object>` 充当长期业务接口。内部索引集合、合法动态 JSON 载荷、框架产生的参数 Map 不属于禁止使用集合的范围。

`MessagingModels.Person`、`Conversation` 含查询投影或展示字段，不应一概改成 DO；`TaskAttachmentFile` 的字节内容也应按用途划为 DTO。初次搬包可保留原类名，语义拆分后再改名。

## 7. MyBatis 的同步调整

以下是最终目标配置示意，不能只改配置而不搬接口和 XML：

```java
@MapperScan(
    basePackages = "com.kaoyan.ai.mapper",
    annotationClass = org.apache.ibatis.annotations.Mapper.class)
```

统一为所有 Mapper 接口标注 `@Mapper`；扫描限定该注解，避免把普通接口注册为 Mapper。分批迁移期间同时扫描新旧根包，完成后移除旧路径，不留重复接口副本。

```yaml
mybatis:
  mapper-locations: classpath*:mapper/**/*.xml
  configuration:
    map-underscore-to-camel-case: true
    local-cache-scope: STATEMENT
    cache-enabled: false
    default-statement-timeout: 30
```

- 当前是 `classpath*:mapper/*.xml`，XML 进入业务子目录后需要递归匹配；迁移期间验证根目录和子目录 XML 均加载。
- XML `namespace` 必须改为对应 Mapper 全限定名，statement `id` 对应接口方法名。
- `resultMap type`、`parameterType`、`resultType`、跨 namespace 的 `resultMap` / `include refid` 随类和接口迁移同步更新。
- 例如 `TeachingMapper.xml` 引用了 `UserAccountMapper.account`，不能只更新本文件的 namespace。
- 本项目优先保留 XML 中的完整类型名，暂不新增全局 type alias 扫描，减少同名类型冲突。
- 复杂筛选、关联、批量 SQL 优先 XML；现有 `MessagingMapper` 注解 SQL 无需为了目录一致立刻重写。不要重复注册同一 namespace + statement ID。
- 普通参数使用 `#{}`。现有通用表名动态替换必须继续使用受控白名单，不允许把前端输入直接拼进表名或排序。

特别检查 `QueryCacheInterceptor`：

1. 更新 `AggregateMapper.findByOwner`、`AggregateMapper.findPayload` 两个硬编码完整 ID。
2. 检查按 Mapper 名和结果类型名排除缓存的规则。把 `UserAccount` 改为 `UserAccountDO` 时必须同步调整；仅搬包不改变 simple name。
3. 验证认证、锁、幂等和任务状态查询保持实时读取，写事务提交后失效，回滚不失效，Redis 故障回源。
4. Mapper 包名变化会影响 statement ID 和查询缓存键。允许新键冷启动；不必清空整台 Redis，需验证新旧实例并行时仍共享正确的失效机制。

Flyway 的 Java 迁移与 SQL 迁移保持现有扫描和历史记录。`persistence.migration` 暂作为明确的例外保留，后续若移动需先核对配置、已应用迁移与 checksum；不得为目录整齐改写已执行迁移。

## 8. 现有代码迁移对应表

表中旧路径均相对 `backend/src/main/java/com/kaoyan/ai`。

| 现有路径/类 | 目标 | 注意事项 |
| --- | --- | --- |
| `api/controller/SchoolController` | `controller.catalog.SchoolController` | 路由和 operationId 保持一致 |
| `api/controller/MessagingController` | `controller.messaging.MessagingController` | 保留 HTTP 契约 |
| `infrastructure/realtime/ChatMessagingController` | `controller.messaging.ChatMessagingController` | 保留 STOMP destination 和消息格式 |
| `api/advice/*` | `web.advice` | 保持异常码、状态码、响应字段 |
| `api/security/*` | `security` | 同步 Security 配置与组件引用 |
| `api/contract/*` | `web.contract`，编排职责后续提取 | 先移动，再拆 ApiExecutor，保留事务与幂等行为 |
| `service/program/ProgramSearchService` | `service.catalog.ProgramSearchService` + `impl.ProgramSearchServiceImpl` | 搜索路由、降级和业务规则留在 Service |
| `service/catalog/*` | `service.catalog`，算法可置 `service.catalog.policy` | 不给纯算法强加 Service 接口 |
| `service/dispatch/*` | `service.dispatch` 暂留 | 契约分派逐步改为业务服务调用，避免一次重写所有入口 |
| `persistence/mapper/ProgramQueryMapper` | `mapper.catalog.ProgramQueryMapper` | 同步 XML、SQL 片段引用和测试 |
| `persistence/mapper/MessagingMapper` | `mapper.messaging.MessagingMapper` | 注解 SQL 可保留 |
| `persistence/mapper/AggregateMapper` | `mapper.record.AggregateMapper` | 同步预热硬编码 ID |
| `persistence/repository/ProgramQueryRepository` | `repository.catalog.ProgramQueryRepository` | 数据源兼容留仓储，业务条件和输出组装分离 |
| `persistence/repository/RecordRepository` | `repository.record.RecordRepository` | 按依赖逐步搬迁，保留通用存储兼容 |
| `persistence/entity/UserAccount` | 先搬至 `model.auth.data`；再评估 `UserAccountDO` | 同步缓存排除规则和 XML 类型 |
| `persistence/entity/ProgramCatalogRow` | `model.catalog.dto.projection.ProgramCatalogRowDTO` | 属于查询投影，不伪装为表对象 |
| `persistence/mybatis/QueryCacheInterceptor` | `infrastructure.mybatis.interceptor.QueryCacheInterceptor` | 缓存语义专项回归 |
| `infrastructure/mq/*` | `infrastructure.messaging.rabbit` 或对应业务消费入口 | 按 Rabbit 客户端与业务处理职责拆分 |
| `infrastructure/learning/*` | Kafka 配置到 `infrastructure.messaging.kafka`；业务 outbox/消费者按职责归属 | 保留发布、确认、重试与事务语义 |
| `task/DailyLearningStatisticsTask` | `task.analytics.DailyLearningStatisticsTask` | 定时入口仅调用服务 |
| `service/program/ProgramSearchOutboxWorker` | `task.catalog.ProgramSearchOutboxWorker`（调度入口部分） | outbox 协调和索引策略留 Service/Manager |
| `service/program/ProgramSearchRebuildRunner` | `infrastructure.bootstrap.ProgramSearchRebuildRunner` | 保留启动参数与重建开关 |
| `common/ApiException`、`common/Jsons` | `common.exception`、`common.util` | 第一批仅移动，异常语义调整另做 |

## 9. 实施顺序与验收

1. **记录基线**：保存当前改动范围，记录现有测试结果、接口契约和启动配置；先区分本地依赖缺失与已有失败。
2. **做一次纵向试迁移**：选择院校查询，从 Controller、Service、Repository、Mapper 到 XML 一起迁移；更新扫描、类型引用和对应测试。第一批仅移动与必要引用修正。
3. **迁移其余业务**：每次一个业务，保留现有类名、路由、数据库结构和行为；确需 Service 接口时，再单独拆出接口和 Impl。
4. **整理通用设施**：迁移 Web、Security、缓存、消息和调度；检查完整类名字符串、反射、配置与脚本引用。
5. **逐业务改强类型对象**：先 Query，再 DO/DTO/VO 和 Converter；每次验证 JSON 字段、空值、日期格式与分页结构。
6. **分离混合职责**：最后拆 ApiExecutor、通用分派及 Repository 中的业务规则。幂等写入、业务写入和事件 outbox 的原子性必须保持，不能只移动 `@Transactional` 注解了事。

验收至少包括：

- Maven 编译和现有单元测试通过，Spring 上下文能启动，Mapper 无漏扫/重复注册，XML 无类型或 statement 解析错误。
- 运行现有后端契约测试；检查 HTTP 路径、operationId、状态码和字段，前端 API 不因目录调整而改变。
- MySQL 验证真实动态 SQL、分页、更新、锁和事务；H2 通过不能替代 MySQL 验证。
- 缓存验证普通命中、预热、认证和锁查询绕过、提交失效、回滚不失效及 Redis 不可用回源。
- 聊天验证 HTTP 与 STOMP 入口、鉴权、消息投递；修改 Rabbit/Kafka 入口时验证 outbox、重试与幂等。
- 全库查找旧包名、namespace 和硬编码 statement ID；保留迁移例外清单，不能简单要求全部旧字符串消失。
- 测试包随业务迁移；可将现有 `*Tests` 逐步统一为 `*Test`，同时核对 Maven/CI 测试选择器。
- 外部依赖不可用的检查必须记为未验证，不得以条件跳过宣称全部通过。

实施后的日常约束：Controller 不直接依赖 Mapper/Repository，业务间不依赖 `impl`，Common 不依赖业务包。可在后续加入 ArchUnit 或静态检查固定这些依赖规则。

## 10. 实施记录

已实施 Controller、Mapper、Repository、模型、公共接入层、消息设施和任务入口迁移，拆分业务服务接口与实现，并调整 MyBatis 扫描、XML 引用及缓存预热路径。另已提取搜索 Manager/Converter、业务操作执行服务和题目偏好业务服务。

目录中的空包和示例类型按实际需要创建；保留现有数据对象类名及 JSON 存储契约，不为目录调整改表，也不强制给每个对象同时创建 DO/DTO/VO。历史迁移保持原位置和执行逻辑；实现清单、兼容边界和实际测试结果见 [实施与验证记录](后端包目录整理实施与验证.md)。
