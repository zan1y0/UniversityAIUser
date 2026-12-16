# Nginx 部署与 CDN 接入

本仓库前后端独立构建。生产入口使用 Nginx 提供前端文件及 HTTPS，并把 `/api/` 原路径转发到 Spring Boot。开发时仍可使用 Vite，开发服务与生产部署互不替代。

## 配置来源

- `frontend/deploy/nginx.conf`：唯一维护的 Docker Nginx 模板。
- `deploy/scripts/sync-nginx.ps1`：从模板生成 Windows 配置，可同步到桌面前端，避免两份配置继续分叉。
- `deploy/scripts/configure-nginx.ps1`：按实际前端目录、后端、证书、端口生成 Windows 配置，执行 `nginx -t` 后才允许启动或重载。
- `compose.production.yml`：独立生产编排，包含 MySQL、后端、前端 Nginx。不要与开发用 `docker-compose.yml` 合并。

Docker 后端显式监听 `0.0.0.0:8080`，仅容器网络可达，不发布数据库和后端端口；上传文件和数据库分别使用持久卷。Redis、RabbitMQ 在这套最小部署中关闭，使用项目已有的数据库回退机制。它不会连接本机已运行的 Oracle、RabbitMQ 或本机 MySQL。

## Docker 生产部署

1. 从仓库根目录复制 `deploy/.env.example` 为 `.env.production`。设置实际域名、数据库普通账号、两组数据库密码和认证密钥。JWT 密钥须使用至少 32 字节随机数的 Base64；邮箱验证码密钥另行生成。
2. 将真实可信的证书链 `fullchain.pem` 和私钥 `privkey.pem` 放入 `TLS_DIRECTORY` 指定的目录。证书必须覆盖 `APP_DOMAIN`，证书目录只读挂载，不会自动申请或续期证书。
3. 配置 SMTP 后才能完成真实邮箱注册、邀请和密码找回。只有首次初始化管理员时填写 `BOOTSTRAP_ADMIN_*`；激活后清空。
4. 默认使用 80、443，确保目标端口可用，再执行以下命令。本机已有 VisualSVN 占用 443 时，不必停止它，可按下方示例选择其他端口。

```powershell
Copy-Item deploy/.env.example .env.production
# 编辑 .env.production 后检查；不会输出展开后的密码。
pwsh -File deploy/scripts/deploy-production.ps1 -CheckOnly
pwsh -File deploy/scripts/deploy-production.ps1
```

本机避开已有服务时，在 `.env.production` 中设置以下内容，并使用覆盖 localhost 的测试证书；公网服务器通常继续使用默认 80/443。

```dotenv
APP_DOMAIN=localhost
HTTP_PORT=8088
HTTPS_PORT=8443
APP_ALLOWED_ORIGINS=https://localhost:8443
APP_PUBLIC_URL=https://localhost:8443
```

自定义端口会同步用于 Nginx 的 HTTP 跳转。预检会拒绝与外部入口不一致的可信来源及邮件地址，避免出现登录来源拒绝或邮件跳到错误端口的问题。

Linux 可使用相同 Compose 文件：

```sh
docker compose --env-file .env.production -f compose.production.yml config --quiet
docker compose --env-file .env.production -f compose.production.yml build
docker compose --env-file .env.production -f compose.production.yml up -d --wait --wait-timeout 240 mysql backend
docker compose --env-file .env.production -f compose.production.yml run --rm --no-deps frontend nginx -t
docker compose --env-file .env.production -f compose.production.yml up -d frontend
```

首次启动 MySQL 会初始化独立数据卷。已有数据卷的密码不会因修改环境变量而自动更改。已有业务库迁移、备份及数据导入须按实际目标环境处理；不要删除卷来解决账号问题。

前端镜像固定使用同源 `/api/v1`，构建上下文排除 `.env`、私钥和本机数据。后端启用 `prod` 的 Secure Cookie、HTTPS 要求与可信代理头处理。Nginx 覆盖转发协议头，避免客户端伪造；不要单独开放后端公网端口。

若 Docker Hub 返回 EOF 或连接超时，可在生产环境文件中把 `MAVEN_IMAGE`、`JAVA_IMAGE` 改为可信镜像代理中的同版本镜像；默认仍使用官方镜像。下载失败不代表部署通过，必须在镜像构建和目标环境验收成功后再切换流量。

证书更新后先执行 `nginx -t`，再重载：

```sh
docker compose --env-file .env.production -f compose.production.yml exec frontend nginx -t
docker compose --env-file .env.production -f compose.production.yml exec frontend nginx -s reload
```

## Windows 本机部署

先准备 Nginx 和证书。以下命令从统一模板生成配置，自动解析真实 `dist` 绝对路径，不依赖桌面副本或旧目录：

```powershell
pwsh -File deploy/scripts/configure-nginx.ps1 -NginxHome D:/tools/nginx `
  -FrontendRoot D:/STUDY/UniversityAIUser/frontend `
  -Backend 127.0.0.1:8080 -Domain localhost `
  -Certificate D:/certs/fullchain.pem -PrivateKey D:/certs/privkey.pem `
  -Build -Start
```

自定义端口可使用 `-HttpPort 8088 -HttpsPort 8443`。后端的可信来源、邮件外链也应使用含正确端口的 HTTPS 地址。`-Reload` 用于重载已有实例，与 `-Start` 互斥。生成的配置位于 `<NginxHome>/conf/university-ai.conf`。停止时使用同一 prefix 和配置：

```powershell
nginx.exe -p D:/tools/nginx/ -c conf/university-ai.conf -s quit
```

同步配置（默认读取仓库内 `frontend/`；如部署在别处再显式传 -FrontendRoot）：

```powershell
pwsh -File deploy/scripts/sync-nginx.ps1
pwsh -File deploy/scripts/sync-nginx.ps1 -FrontendRoot D:/STUDY/UniversityAIUser/frontend
```

## 接入 CDN 时的规则

优先采用同域名 CDN：浏览器 → CDN → 本项目 Nginx → 后端。前端资源仍使用 `/assets/`，无需改变 Vue Router 或 API 地址，也不需要引入第三方脚本 CDN。

| 路径/响应 | 源站策略 | CDN 策略 |
| --- | --- | --- |
| `/assets/*` 成功响应 | `public, max-age=31536000, immutable` | 尊重源站，允许缓存 |
| 缺失静态资源及错误 | `no-store` | 关闭负缓存，不把 404 缓存一年 |
| HTML，包括 SPA 回退 | `no-cache` | 初期直接绕过 CDN 缓存；浏览器重新验证 |
| `/api/*`，含文件下载、认证 | `no-store` | 强制绕过缓存，透传 Cookie、Authorization、Origin、CSRF 和幂等头 |
| `/api/v1/events` | 关闭缓冲、代理缓存和 Gzip，30 分钟代理超时 | 开启流式透传；若服务商不支持 SSE 则该路径旁路 CDN |
| `/api/v1/ws` | 转发 `Upgrade`/`Connection`，1 小时读写超时，关闭缓冲 | WebSocket 站内消息通道；不支持 WebSocket 的 CDN 需该路径旁路 |
| 其他非哈希文件 | `no-store` | 默认不缓存，逐项确认后再开放 |

CDN 到源站使用 HTTPS 并验证证书；Host 和 TLS SNI 使用实际源站域名。不要采用 CDN 到源站为 HTTP 的模式，否则本配置会产生 HTTPS 跳转问题。只发布哈希静态资源缓存规则，不启用全站强制缓存。带 `Set-Cookie` 的业务响应不能进入共享缓存。

接入前需要实际公网域名、证书、可达的源站和 CDN 服务商账号。DNS 切换后再次运行验收，另检查服务商的缓存命中响应头、首次回源、再次命中及更新后新哈希资源可访问；这些无法由本地测试替代。

发布先使新资源可用，再切换 HTML；CDN 缓存不保证旧资源永远保留，源站也应保留上一版本哈希资源直至旧页面退出。若使用当前单实例镜像替换方式，发布后旧页面可能需要刷新；上线多版本无中断发布时应使用版本目录或对象存储保留旧资源。

## 大文件传输相关配置

项目支持 300 MiB 以内的分片上传、小文件批量上传、带进度的上传下载、多路并发下载和断点续传。仓库中的 `frontend/deploy/nginx.conf` 与 `nginx.windows.conf` 已包含下列配置，部署到新环境时照抄即可。

| 指令 | 取值 | 为什么需要 |
| --- | --- | --- |
| `client_max_body_size` | `512m` | 业务上限 300 MiB、单片最大 8 MiB，留出重试与 multipart 边界余量 |
| `proxy_request_buffering` | `off` | 请求体直接流给后端，Nginx 不再先把整个包落盘再转发 |
| `proxy_read_timeout` / `proxy_send_timeout` | `30m`（`/api/`） | 300 MiB 分片合并实测约 2 秒，但慢网络下的整包上传下载需要长超时 |
| `worker_processes` / `worker_connections` | `auto` / `4096` | 多路并发下载时，单进程连接数不足会表现为 502 |
| `gzip` | `/api/` 下不启用 | 压缩二进制无收益，还会让 `Content-Length` 与 Range 语义失真 |

### Range 与断点续传

下载接口返回 `Accept-Ranges: bytes`、`ETag` 和 `Content-Length`，接受 `Range: bytes=...` 并回 `206 Partial Content`，越界回 `416`，条件命中回 `304`。Nginx 默认透传这些响应头，不需要额外配置，但必须保证两点：

- 不要给 `/api/` 开 `proxy_cache`，否则 206 与 200 会混用；
- 不要在 `/api/` 下开 `gzip`，否则 `Content-Range` 与实际字节数对不上，前端续传会算错偏移。

前端续传使用 `If-Range` 携带上次拿到的 `ETag`。服务端文件若被替换，`ETag` 变化，服务端回 `200` 全量响应，前端会自动丢弃已下载部分重新开始。

### X-Accel-Redirect（可选开关）

默认由 Spring 直接流式输出（`app.files.x-accel-enabled=false`）。打开后后端只回 `X-Accel-Redirect` 响应头，字节由 Nginx 用 `sendfile` 直发磁盘，可以显著降低 Java 进程的堆与 I/O 压力。

对应的内部 location 已经写在配置里：

```nginx
location /_protected/ {
  internal;
  alias /data/files/;   # Windows 本机由 configure-nginx.ps1 替换成实际目录
  sendfile on;
  tcp_nopush on;
}
```

`internal` 保证外部无法直接拼这个路径绕过鉴权。开启该开关后 Range、`If-None-Match` 与断点续传仍由 Nginx 原生处理，`206`/`416` 行为不变，但 `alias` 必须指向 `app.files.directory` 的同一个目录，否则一律 404。

## 验收脚本

PowerShell 7：

```powershell
pwsh -File deploy/scripts/test-nginx.ps1 -BaseUrl https://你的域名 -HttpUrl http://你的域名
```

默认严格验证证书。只有本机自签测试时才传 `-AllowUntrustedCertificate`，这不会写入系统信任库。默认报告写到忽略提交的 `.local-data/nginx-verification.json`。

需要验证登录、文件上传下载、SSE 首帧与心跳、WebSocket 握手与心跳、刷新凭证及测试文件清理时，使用专门测试账号：

```powershell
pwsh -File deploy/scripts/test-nginx.ps1 -BaseUrl https://你的域名 -HttpUrl http://你的域名 `
  -Email 测试账号邮箱 -PasswordFile 本机密码文件路径
```

密码文件放在仓库忽略的本机目录中，脚本不会将密码写入报告。这组检查会创建并删除一张测试图片；不要使用真实业务账号。实际通过项与验证范围见 `docs/Nginx部署验收记录.md`。

参考：[Nginx 响应头模块](https://nginx.org/en/docs/http/ngx_http_headers_module.html)、[反向代理模块](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)、[Docker Compose 变量规则](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/)。
