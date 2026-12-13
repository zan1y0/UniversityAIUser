# 认证续期与 HTTPS 部署

Nginx 配置统一、Docker 编排和 CDN 准备工作的最新说明见 [Nginx部署与CDN接入](Nginx部署与CDN接入.md)，真实验证范围见 [验收记录](architecture.md)。本文件保留认证设计说明。

本次补齐 PPT 第 11、12、18、22 页对应的刷新令牌、空闲失效和 HTTPS 配置。开发环境仍可使用 localhost HTTP，生产环境必须经 HTTPS 访问。

## 登录态规则

| 配置 | 默认值 | 行为 |
| --- | --- | --- |
| APP_JWT_TTL_SECONDS | 900 | 访问 JWT 15 分钟有效 |
| APP_JWT_REFRESH_TTL_SECONDS | 604800 | 刷新凭证最多 7 天有效，刷新不会顺延这条绝对期限 |
| APP_JWT_IDLE_TIMEOUT_SECONDS | 1800 | 30 分钟没有通过认证的 API 请求后失效 |

登录和注册同时签发 `AUTH_TOKEN`、`REFRESH_TOKEN`。两者均为 HttpOnly、SameSite=Lax Cookie，生产环境强制 Secure，带 Max-Age。刷新凭证为 256 位加密随机数，数据库只保存 SHA-256 摘要，不保存原文。这里的 SHA-256 用于高熵随机凭证，用户密码继续使用 BCrypt。

`POST /api/v1/auth/refresh` 不要求访问 JWT 尚未过期，但必须携带刷新 Cookie、SESSION Cookie 和 `X-CSRF-Token`。成功返回 204，并通过 Set-Cookie 轮换两种凭证。旧访问 JWT 立即失效。重复使用已轮换的刷新凭证会撤销该会话，其他设备上的独立会话不受影响。刷新时重新校验账号状态、角色和 authVersion，不能绕过停用、密码重置、邮箱变更和角色撤销。

`POST /api/v1/auth/logout` 和兼容的 `/api/v1/session/logout` 都撤销访问与刷新凭证。访问 JWT 已经过期仍可退出；重复退出返回 204，CSRF 校验仍然生效。账号级撤销继续统一删除 auth_tokens，因此也会撤销同一行内保存的刷新凭证。

空闲时间按服务端收到的已认证请求计算。SSE 服务端验签和心跳不会更新空闲时间；站内消息 WebSocket 的 STOMP 心跳与周期复核也不更新空闲时间。前端轮询属于请求，会更新空闲时间；此规则不是浏览器鼠标键盘无操作检测。刷新后的 JWT 有效期不会超过原会话的 7 天绝对期限。

前端统一请求客户端仅在收到 `401 UNAUTHENTICATED` 后尝试续期，续期成功后重试一次原请求，保留正文和幂等键。403 不会触发刷新。并发请求共用一次续期；支持 Web Locks 的浏览器还会协调同源标签页，避免重复提交旧刷新凭证。SSE 断开时也通过该客户端确认认证状态，再重建连接和同步页面数据。站内消息 WebSocket 被服务端以 4401（令牌失效/会话撤销）关闭时，同样先走一次认证续期再重连；4403（角色不再允许聊天）直接回登录页。

## 数据库升级

H2 与 MySQL 均新增 `V20__refresh_and_idle_sessions.sql`。应用启动时由 Flyway 自动执行，原有迁移文件未修改。升级前的访问令牌可以按原有效期使用，但没有刷新凭证，用户重新登录后获得完整续期能力。

MySQL 请先在测试库验证迁移，再按原部署方式重启后端。不要手工修改 flyway_schema_history，不要把 H2 迁移复制到已有 MySQL 数据库手工重复执行。

## 生产后端配置

设置以下环境变量后启用 `prod` profile：

```text
SPRING_PROFILES_ACTIVE=prod
APP_JWT_SECRET=<至少32字节随机数的Base64编码>
APP_ALLOWED_ORIGINS=https://你的域名
APP_PUBLIC_URL=https://你的域名
MYSQL_USER=<数据库账号>
MYSQL_PASSWORD=<数据库密码>
```

其他数据库及 SMTP 配置沿用 `.env.example`。不要把真实密钥、授权码和证书私钥提交到 Git。

prod 配置启用 Secure Cookie、强制 HTTPS 和 Tomcat 原生代理头处理。后端应仅由可信 Nginx/网关访问，公网只开放 Nginx 的 80、443 端口。Nginx 必须覆盖 `X-Forwarded-Proto`；不要允许外部绕过代理直接访问应用端口。多实例部署还需共享用于 CSRF 的 Servlet Session，或在负载均衡器配置会话保持。

## Docker Nginx

前端 Dockerfile 使用官方 Nginx 镜像的模板渲染功能。`deploy/nginx.conf` 中的 `${APP_DOMAIN}` 由容器环境变量替换。设置 `APP_DOMAIN=你的域名`，映射 `80:80`、`443:443`，把可信证书链和私钥以只读方式挂载到：

```text
/etc/nginx/tls/fullchain.pem
/etc/nginx/tls/privkey.pem
```

上游 `backend:8080` 要在同一受信 Docker 网络中可解析；如果后端地址不同，调整 upstream。80 端口只返回 308 跳转，443 提供 TLS 1.2/1.3，发送 HSTS。SSE 保留关闭缓冲和长超时配置，普通 API 响应禁止缓存。

证书必须覆盖 APP_DOMAIN；缺少证书时 Nginx 不会启动。此配置不会自动申请证书或修改系统证书信任。

## Windows Nginx

桌面前端的 `deploy/nginx.windows.conf` 已从统一模板重新生成，默认入口为 `https://localhost`，静态目录指向桌面项目实际的 dist。证书放在 Nginx 安装目录下的 `conf/tls/fullchain.pem`、`conf/tls/privkey.pem`。推荐使用仓库 `deploy/scripts/configure-nginx.ps1` 按实际安装目录、端口和证书路径生成配置。localhost 使用本机已信任且含 localhost SAN 的证书；公网使用实际域名对应的可信证书。

先构建前端，再使用目标 Nginx 执行语法检查：

```powershell
npm.cmd run build
nginx.exe -t -p <Nginx安装目录>/ -c conf/nginx.windows.conf
```

检查成功后再按现有 Nginx 运维方式加载配置。切换到生产后端时，从 HTTPS 入口登录，避免在 HTTP 页面使用 Secure Cookie。

## 验收

1. 注册或登录后，在浏览器中确认两类 Cookie 的 HttpOnly、SameSite、有效期，以及 HTTPS 下的 Secure。
2. 访问令牌过期、尚未达到空闲期限时，普通请求自动刷新后成功；网络面板可看到一次 POST /auth/refresh。
3. 空闲期限或刷新绝对期限到达后，续期失败并要求重新登录。
4. 退出后重放旧访问和刷新凭证，均无法恢复登录。
5. 向刷新接口不带 CSRF、使用不可信 Origin 或重放已使用刷新凭证，均被拒绝。
6. 访问 HTTP 地址得到 HTTPS 跳转，HTTPS 使用受信任且域名匹配的证书。

自动验证包括认证与权限集成测试、刷新轮换/重放/空闲失效测试、prod HTTPS 与 Cookie 测试、前端并发续期测试，以及 OpenAPI 控制器路由一致性校验。真实公网证书、DNS 和目标服务器上的启用状态需在实际部署环境验证。
