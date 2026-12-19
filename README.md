# UniversityAIUser

大学生考研 AI 导学系统。前端、后端和 Flink 作业统一使用本仓库管理，各工程独立安装依赖、运行、构建和部署。

## 目录

| 路径 | 职责 |
| --- | --- |
| `frontend/` | Vue 3、TypeScript、Vite、Pinia，独立 npm 工程 |
| `backend/` | Java 17、Spring Boot 3.3.5、MyBatis、Flyway，独立 Maven 工程 |
| `flink/` | 行为画像和学习推荐，独立 Maven 作业 |
| `model-serving/` | 知识追踪推理服务（FastAPI + PyTorch），独立 Python 工程 |
| `model-training/` | 训练、评估与实验脚本；权重产物在 `outputs/checkpoints/`（不入 Git） |
| `database/` | MySQL 初始化、模型、题库数据、PostgreSQL/pgvector 验证脚本 |
| `deploy/` | 生产环境模板、部署及 Nginx 管理脚本 |
| `contracts/`、`apifox/` | API 契约和请求集合 |
| `scripts/`、`tools/` | 契约生成、数据采集与导入、学习链路工具 |
| `docs/` | 架构、接口、数据库、运维及保留的设计资料 |

完整文件树见 [project-tree.txt](docs/project-tree.txt)，迁移与验证记录见 [monorepo-migration.md](docs/monorepo-migration.md)。

## 环境要求

JDK 17、Maven 3.9、Node.js 22.12 或以上、npm。快速开发使用 H2；MySQL 模式需要 MySQL 8。Redis、RabbitMQ、Kafka/Flink、Elasticsearch 按功能和配置启用。模型推理服务需要 Python 3.10 与 CPU 版 PyTorch，依赖见 `model-serving/requirements.txt`；其余 Python 工具按实际导入依赖安装。

## 前端启动与构建

```powershell
cd frontend
npm ci
Copy-Item .env.example .env.local
npm run dev
```

访问 `http://127.0.0.1:5173`。`frontend/.env.local` 的 `API_PROXY_TARGET` 默认为 `http://127.0.0.1:8080`，须与后端端口一致。浏览器使用 `/api/v1` 相对路径；Vite 代理同时转发 `/api/v1/ws` 的 WebSocket 升级。`VITE_` 变量会公开到浏览器，禁止存放密钥。

执行 `npm test` 验证单元测试，`npm run build` 执行类型检查和生产构建，产物为 `frontend/dist/`。`npm run preview` 预览产物。`npm run test:e2e` 需要 Playwright 所需浏览器；请求桩测试不能代替真实数据库联调。

## 后端启动与构建

IDEA 导入 `backend/pom.xml`，所有后端运行配置的工作目录设为 `backend/`。

```powershell
cd backend
$env:LOCAL_STUDENT_PASSWORD = '<设置自己的本地种子密码>'
# 启动/恢复学习推荐所需 Kafka、ZooKeeper、Flink（推荐）
powershell -NoProfile -ExecutionPolicy Bypass -File ../scripts/start-learning.ps1
# 确定不需要推荐基础设施时再显式关闭
# $env:APP_LEARNING_KAFKA_ENABLED = 'false'
./scripts/start-local.ps1
```

跨平台可执行 `mvn spring-boot:run -Dspring-boot.run.profiles=local`。H2 文件位于 `backend/.local-data/`。MySQL 模式参考根 `.env.example`，使用进程环境或被忽略的 `backend/.local-data/mysql-local.properties`、`auth-local.properties` 等文件提供真实配置，再运行 `backend/scripts/start-mysql.ps1`（默认先启动/恢复学习推荐基础设施，不需要时加 `-SkipLearningInfra`）。Spring Boot **不会自动加载根 `.env`**。JWT 初始化工具为 `backend/scripts/setup-local-auth.ps1`。

```powershell
cd backend
mvn test
mvn package
java -jar target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar --spring.profiles.active=mysql
```

接口入口为 `/api/v1`，CSRF 获取接口为 `GET /api/v1/session/csrf`。站内消息实时通道为 `ws(s)://<host>/api/v1/ws`（STOMP），握手复用浏览器 Cookie；协议、部署与回退见 [实时聊天WebSocket重构](docs/实时聊天WebSocket重构.md)。回归结果及外部服务验证边界见迁移记录。

逻辑回归、规则等轻量能力与 `ai-mode-b-mysql.md` 一致；真实推理、缺省字段和无作答时的空值语义见 [模型服务接口契约与后端实现清单](docs/模型服务接口契约与后端实现清单.md)。后端降级、版本登记与回滚约束见 [模型训练后端接入说明](docs/模型训练后端接入说明.md)，模型权重落位、默认版本选择和本地验证结果见 [模型文件落地与本地运行](docs/模型文件落地与本地运行.md)。

## 模型服务启动

在已装好 PyTorch 的 Python 环境中：

```powershell
pip install -r model-serving/requirements.txt
pwsh -File scripts/start-demo.ps1   # 或单独：cd model-serving; python -m uvicorn app.main:app --port 8100
```

模型服务默认监听 `127.0.0.1:8100`，读取 `model-training/outputs/checkpoints/dkt_b_noid100.pt`，`/health` 自报 `modelVersion=kt-dkt-noid-v1`；后端 `AI_KT_MODEL_VERSION` 必须与之相同，否则静默降级为规则版本。权重被 `.gitignore` 忽略，clone 后需从交付包放回 `model-training/outputs/checkpoints/`。

## 部署

根 `docker-compose.yml` 提供开发 MySQL、Redis、RabbitMQ，先在根 `.env` 填写 `MYSQL_ROOT_PASSWORD`，再执行 `docker compose up -d`。该编排不启动前后端。

生产配置复制 `deploy/.env.example` 到根 `.env.production`，填写域名、证书目录、数据库和随机密钥，再执行：

```powershell
./deploy/scripts/deploy-production.ps1 -CheckOnly
./deploy/scripts/deploy-production.ps1
```

`compose.production.yml` 分别从 `backend/`、`frontend/` 构建镜像。独立镜像命令为 `docker build -t university-backend backend` 和 `docker build -t university-frontend frontend`。Nginx 模板保留在 `frontend/deploy/`，保证前端可独立构建；Windows 管理工具在 `deploy/scripts/`。

学习推荐编排为根 `docker-compose.learning.yml`，挂载 `flink/learning-recommendation-job/target/`。容器配置自动重启，Flink 通过 ZooKeeper HA 恢复作业，`job-submit` 自动提交缺失的学习作业；可用 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start-learning.ps1` 一键启动并等待作业运行。见 [运行说明](docs/learning-recommendation.md)。

## 协作

根目录只保留一个 `.git`，不使用 submodule。原桌面前端保留为迁移来源，后续统一在本仓库 `frontend/` 开发。根 `.gitignore` 排除本机凭据、数据库、依赖、日志、IDE 缓存和构建产物。

参阅 [接口](docs/api.md)、[架构](docs/architecture.md)、[数据库](docs/database.md)。
