# UniversityAIUser Docker 演示交付流程（v1.1.0）

```mermaid
flowchart TD
    subgraph BUILD["准备 Linux amd64 镜像"]
        direction LR
        VUE["Vue 静态产物 dist/ + Nginx 配置"] --> FRONT["前端镜像"]
        BOOT["Spring Boot JAR（含 Flyway 迁移）"] --> BACK["后端镜像（双实例共用）"]
        JOB["Flink 推荐作业 JAR + 提交脚本"] --> FLINK["Flink 镜像"]
        THIRD["MySQL、Redis、RabbitMQ、Elasticsearch<br/>Mailpit、Kafka、ZooKeeper"]
    end

    FRONT --> IMAGES["导出 10 个镜像<br/>images.tar.gz + images.sha256"]
    BACK --> IMAGES
    FLINK --> IMAGES
    THIRD --> IMAGES
    IMAGES --> ZIP["UniversityAIUser-Docker-1.1.0.zip"]
    FILES["两份 Compose、启停脚本、Nginx 配置<br/>使用说明和验收记录"] --> ZIP

    subgraph RUN["接收方 Windows · Docker Desktop（Linux 容器）"]
        direction TB
        START["解压，双击 启动.cmd"] --> CONFIG["start.ps1 生成本机运行配置和随机凭据"]
        CONFIG --> LOAD["首次启动校验 SHA-256 并导入镜像"]
        LOAD --> UP["Compose 启动本地镜像"]
        UP --> MYSQL["MySQL 空卷初始化，Flyway 迁移<br/>应用生成演示数据"]
        MYSQL --> ES["后端初始化 Elasticsearch 索引"]
        UP --> KAFKA["初始化 Kafka Topic 和 Flink 状态目录"]
        KAFKA --> READY["提交 Flink 推荐作业并等待 RUNNING"]
        ES --> WEB["Nginx 转发到双后端<br/>学生登录或经 Mailpit 激活管理员"]
        READY --> WEB
    end

    ZIP --> START
```

Web 默认地址为 `http://127.0.0.1:18088`，Mailpit 默认地址为 `http://127.0.0.1:18089`。交付包内的 Nginx 配置供查阅，运行时由前端镜像提供。

如果交付要求保留原有题库、用户记录或附件，还需要单独交付 MySQL 业务数据备份和附件备份，并验证恢复。

实际配置见 [基础服务 Compose](../deploy/delivery/compose.yml)、[学习推荐 Compose](../deploy/delivery/compose.learning.yml)、[启停与首次登录说明](../deploy/delivery/使用说明.md)和[本机验收记录](../deploy/delivery/验收记录.md)。
