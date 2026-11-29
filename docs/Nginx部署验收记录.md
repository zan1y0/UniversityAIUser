# Nginx 部署验收记录

日期：2026-11-26（Asia/Shanghai）。本次完成配置统一和真实本机验证；公网 DNS、生产证书及 CDN 服务商尚未接入。

## 已完成的工程变更

- 仓库与桌面前端使用相同的 Nginx 模板，Windows 配置自动生成，修正失效的静态目录。
- HTTPS、HTTP 跳转、SPA 回退、API 原路径代理、上传限制、Gzip 和 SSE 代理配置已补齐。
- 哈希资源成功响应缓存一年，404 和其他错误不长期缓存；HTML 要求重新验证，API 和私有文件禁止缓存。
- 前端 Docker 多阶段镜像构建成功，APP_DOMAIN 模板渲染及镜像内 `nginx -t` 成功，缓存使用的 Nginx 变量未被环境替换破坏。
- 增加独立生产 Compose、后端 Dockerfile、证书与变量预检、后端健康等待、Windows 配置生成及运行验收脚本。
- 生产 Compose 模型、必需变量、证书文件、JWT 格式检查及四个 PowerShell 脚本的语法检查通过。
- Windows 配置生成、检查、启动及重载流程已真实执行通过。

## 环境与隔离

Docker Desktop 启动后，引擎为 29.8.0，Compose 为 v5.5.1。已有 Oracle 和 RabbitMQ 容器未被删除、改配或停止。Windows 443 被 VisualSVN 的 `vsvnhttpsvc` 占用，因此本次没有在该端口启动项目。

测试后端启用 `prod`，使用独立内存 H2、随机 JWT/邮箱密钥和随机密码的联调账号；没有迁移或修改已有 MySQL 数据。证书为只供本机验收的自签 localhost 证书，脚本显式跳过其信任校验，没有安装到系统信任库。测试没有覆盖真实邮件投递。

验收结束后，已停止本次 Windows 测试进程，删除本次 Docker 测试容器、测试上传卷和测试网络；最终前后端镜像及 JSON 报告保留。本机 Oracle、RabbitMQ 继续运行。本次没有启动常驻生产应用，也没有切换公网流量。

| 验证路线 | 入口 | 结果 |
| --- | --- | --- |
| Windows Nginx → 生产模式测试后端 | HTTP 8088，HTTPS 8443 | 21 项通过 |
| Docker Nginx → 同一隔离测试后端 | HTTP 18088，HTTPS 9443 | 21 项通过 |
| 完整前端镜像 → 独立 Java 17 非 root 后端容器 | HTTP 18088，HTTPS 9443 | 21 项通过 |
| 最终前端镜像 → 最终后端镜像及独立上传持久卷 | HTTP 18088，HTTPS 9443 | 21 项通过 |

Windows 检查使用 Nginx 1.28.0；容器检查使用官方 `nginx:stable-alpine`，运行版本 1.30.8。前端最终镜像为 `university-ai-frontend:cdn-ready`，同时支持默认 443 和自定义外部 HTTPS 端口。

## 真实请求检查项

1. HTTP 跳转 HTTPS，路径及查询参数保持。
2. HTTPS 首页返回 200。
3. HTML 带 `no-cache`。
4. HTTPS 安全响应头存在。
5. 页面引用哈希资源。
6. 静态资源允许公共缓存一年并带 immutable。
7. 不存在的资源返回 404 且 no-store。
8. 深层路由刷新正常回退 HTML。
9. API 原路径到达后端，无 HTTPS 跳转循环。
10. API 响应禁止缓存。
11. SESSION Cookie 含 Secure 与 HttpOnly。
12. 匿名访问私有文件被拒绝且响应禁止缓存。
13. 经 Nginx 登录成功。
14. 访问和刷新 Cookie 均启用 Secure 与 HttpOnly。
15. 图片 multipart 上传成功。
16. 鉴权下载返回原始字节且禁止缓存。
17. SSE 返回正确媒体类型且禁止缓存。
18. SSE connected 首帧即时到达。
19. SSE heartbeat 持续到达。
20. 刷新凭证正常轮换。
21. 删除本次上传的测试图片成功。

机器可读报告位于忽略提交的 `.local-data/nginx-verification.json` 和 `.local-data/nginx-verification/` 下的 JSON 文件；最终生产镜像的报告为 `production-images-report.json`，不含登录密码或令牌。最终镜像采用原始 Nginx 模板，仅通过环境变量指定外部 HTTPS 9443 端口；后端以 UID 10001 运行，没有发布后端端口。图片上传下载验证覆盖独立持久卷的写入权限。

## 构建及后端检查

- 仓库前端 `npm run build` 成功，包含 TypeScript 类型检查。
- 后端 `mvn -Dmaven.test.skip=true package` 成功。
- `ProductionSecurityTests`：2 项通过，验证生产 HTTPS 要求及认证 Cookie 属性。该测试是补充证据，前面的 Nginx 验收使用真实网络请求。
- 前后端完整 Docker 源码镜像均构建成功，最终标签为 `university-ai-frontend:cdn-ready`、`university-ai-backend:cdn-ready`。后端构建使用官方镜像的 DaoCloud 代理；Docker Hub 元数据 EOF 和 Ubuntu HTTP 仓库 500/502 已通过镜像代理、官方 HTTPS 软件源、重试及缓存解决。Maven 构建统一从 Central 获取已发布依赖。
- 最终后端镜像内 `id -u` 为 10001，`ffprobe` 可执行，Compose 使用的同一条内部健康检查请求返回 200。
- 默认 80/443 和自定义 8088/8443 两种 Compose 参数均通过配置预检；自定义端口同时验证了可信来源和外部邮件 URL 的一致性。

## 接入 CDN 的边界

代码与本机源站链路已具备同域名静态资源 CDN 所需的代理和缓存行为。完整 MySQL 生产 Compose 启动、公网受信证书、源站可达性和 CDN 命中率必须在目标部署环境验收，不能把本次 H2 测试解释为生产 MySQL 发布通过。

接入时仍需实际域名、目标服务器和证书，设置 CDN 仅缓存成功的 `/assets/*`，绕过 HTML 与所有 `/api/*`，并支持 SSE 流式透传。详细命令见 [Nginx部署与CDN接入](Nginx部署与CDN接入.md)。
