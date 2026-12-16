# 本地 Docker Elastic Stack

该目录用于在本机 Docker 中运行 Elasticsearch 9.5.7 与 Kibana 9.5.7。原 `D:\Elastic` 本机安装及对应桌面快捷方式已删除，当前只保留 Docker 版本。

## 启动与停止

在项目根目录执行：

```powershell
docker compose -f deploy/elastic-stack/docker-compose.yml `
  --env-file .local-data/docker-elastic/stack.env up -d
```

服务已设置为 `restart: unless-stopped`，并且只绑定本机回环地址。停止但保留数据：

```powershell
docker compose -f deploy/elastic-stack/docker-compose.yml `
  --env-file .local-data/docker-elastic/stack.env stop
```

不要执行 `docker compose down -v`，否则会删除 `kaoyan-elasticsearch-config`、`kaoyan-elasticsearch-data`、`kaoyan-kibana-data` 三个命名卷。

## 访问

- Elasticsearch（HTTPS + Basic Auth）：`https://127.0.0.1:9200`
- Kibana：`http://127.0.0.1:5601`
- 浏览器登录及 Elasticsearch 外部访问用户名为 `elastic`，密码见 `.local-data/es-local.properties` 的 `ES_PASSWORD`（与 `.local-data/docker-elastic/stack.env` 中同名变量一致）。
- Kibana 自身连接 Elasticsearch 使用 `elastic/kibana` 服务账号令牌，令牌保存在 `.local-data/docker-elastic/stack.env` 的 `KIBANA_SERVICE_ACCOUNT_TOKEN`；这不是浏览器登录凭据。

## 凭据、证书与后端配置

敏感文件位于 `.local-data/docker-elastic/`（已由 `.gitignore` 忽略）：

- `stack.env`：`ES_PASSWORD`、`ES_JAVA_OPTS`、`KIBANA_ENCRYPTED_SAVED_OBJECTS_KEY`、`KIBANA_REPORTING_KEY`、`KIBANA_SECURITY_KEY`、`KIBANA_SERVICE_ACCOUNT_TOKEN`
- `certs/http_ca.crt`：Elasticsearch HTTP CA 证书，也以只读方式挂载给 Kibana

后端读取 `.local-data/es-local.properties` 中的 `ES_URL`、`ES_USERNAME`、`ES_PASSWORD` 和 `ES_CA_CERT`；其中 `ES_CA_CERT` 已指向 Docker 部署使用的 `.local-data/docker-elastic/certs/http_ca.crt`。

Windows 自带 `curl.exe` 校验本地 HTTPS 时，如果出现 `schannel: the revocation status is unknown`，加 `--ssl-no-revoke`：

```powershell
curl.exe --ssl-no-revoke --cacert .local-data/docker-elastic/certs/http_ca.crt `
  --user "elastic:<password>" https://127.0.0.1:9200/_cluster/health?pretty
```

## 数据与配置卷

- 配置卷：`kaoyan-elasticsearch-config`（`/usr/share/elasticsearch/config`）
- 数据卷：`kaoyan-elasticsearch-data`（`/usr/share/elasticsearch/data`）
- Kibana 数据卷：`kaoyan-kibana-data`（`/usr/share/kibana/data`）

旧本机安装中的索引已通过快照迁移到 Docker 的数据卷。当前用户在 Kibana 中可见的两个索引均健康：

- `program-search-v20261209232709`：212,323 条文档
- `program-search-v20261210084605312-492aacca`：212,323 条文档，由别名 `program-search` 指向

这三个命名卷由迁移过程预置，不是 Docker Compose 创建的，因此 `compose up` 时可能出现 `already exists but was not created by Docker Compose` 警告；只要卷名不变可以忽略该警告。

## 验证结果（2026-12-15）

- `kaoyan-elasticsearch`、`kaoyan-kibana` 均为 `running (healthy)`，重启次数均为 0。
- Elasticsearch 集群状态 `green`，54 个主/副本分片全部活跃；通过 `program-search` 别名搜索 `match_all` 返回 212,323 条文档且未超时。
- Kibana `/api/status` 为 `available`（版本 9.5.7，`All services and plugins are available`）。
- 已用真实浏览器验证 `elastic` 账号登录成功，并在 Kibana「索引管理」中确认上述两个索引、`green` 状态及 212,323 文档数。验证截图位于 `.local-data/docker-elastic/verify/kibana-login.png`、`kibana-indices.png`。
- 原 `D:\Elastic` 目录和两个旧桌面快捷方式均已删除，检查结果为不存在。
