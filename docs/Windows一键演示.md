# Windows 本机一键演示

首次双击仓库根目录的 `配置演示.cmd`，以后双击 `启动演示.cmd`。

配置入口安装/修复前端依赖，构建当前源码的后端 JAR 和 Flink 作业，再启动现有的 Elasticsearch、Kibana、Kafka、ZooKeeper、Flink 和 RabbitMQ。首次需要下载依赖和镜像；源码改动后重新配置。

启动入口不重新构建。它等待 Docker Desktop，检查已有 MySQL、Redis，启动中间件并等待 ES/Kibana 健康和 Flink 作业运行，然后启动后端、前端并打开 http://127.0.0.1:5175 。后端端口为 8082，避免影响原来的 8080/5173 实例。重复点击会复用本入口登记的进程；遇到未知端口占用会报错，不结束进程。

本入口针对当前电脑已完成初始化的环境，不是全新电脑安装器。预先需要 Docker Desktop、PowerShell 7（pwsh）、Java、Maven、Node.js，以及已有 MySQL 业务库、Redis、本机认证配置和搜索索引。读取 `backend/.local-data/` 下的现有连接配置，以及 `.local-data/docker-elastic/stack.env`；不覆盖密码，不重建索引，不灌入演示数据。RabbitMQ 复用当前名为 `rabbitmq` 的容器。

MySQL/Redis 端口不可达时，只尝试启动名称以 mysql/redis 开头且唯一匹配的 Windows 服务；可能需要管理员权限。Docker Desktop 首次安装、登录、虚拟化和 WSL 初始化需要提前完成。

手动检查（不启动服务、不构建）：

```powershell
pwsh -NoProfile -File scripts/demo-local.ps1 -Mode Check
```

命令行启动且不打开浏览器：

```powershell
pwsh -NoProfile -File scripts/demo-local.ps1 -Mode Start -NoBrowser
```

日志和进程登记保存在 `.local-data/demo-local/`。若启动失败，查看窗口报错及 `backend.err.log`、`backend.out.log`、`frontend.err.log`。配置完成不表示业务功能全部验收；演示前还需实际检查登录、搜索、作答、推荐和聊天。AI 模型/外部接口沿用已有后端配置，本入口不另行启动 Python 模型服务。
