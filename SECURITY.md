# 安全加固说明

本文档记录本轮安全加固的实现范围、配置方式、兼容性与部署要求。对应审计与整改建议见 [安全审计报告](docs/security/2026-12-16-安全审计报告.md) 与 [接口文档](docs/api.md)。

## 1. 实现概览

| 加固项 | 位置 | 说明 |
| --- | --- | --- |
| 安全响应头 | `backend/src/main/java/com/kaoyan/ai/security/SecurityHeaderFilter.java` | 所有响应追加 `X-Content-Type-Options`、`X-Frame-Options`、`Referrer-Policy`、`Permissions-Policy`、COOP/CORP、CSP；HTTPS 下追加 HSTS。文档页使用允许内联脚本/样式的 CSP，API 使用严格 CSP。 |
| 上传大小限制 | `application.yml` + `web/advice/ApiAdvice.java` | multipart 单文件 10MB、整请求 11MB，超限统一 `413 PAYLOAD_TOO_LARGE`。 |
| 传输内容加密 | `backend/.../security/crypto/TransportCipher.java`、`web/crypto/DecryptBodyArgumentResolver.java`、`frontend/src/api/transportCrypto.ts` | 握手令牌 + HKDF 派生密钥 + AES-256-GCM（AAD 绑定令牌），默认关闭、可按环境强制。 |
| 数据库字段加密 | `backend/.../security/crypto/FieldCipher.java`、`service/messaging/impl/MessagingServiceImpl.java` | 消息正文、好友申请留言、教学通知标题/正文以 `v1:` 密文落库，API 返回明文。历史明文按原值读取，无需停机迁移。 |
| 配置项加密 | `backend/.../security/crypto/ConfigDecryptionPostProcessor.java` | 支持 `ENC(...)` 配置值，由 `APP_CONFIG_MASTER_KEY` 在启动时解密。 |
| 出站请求白名单 | `backend/.../infrastructure/outbound/OutboundUrlGuard.java` | 模型、搜索等出站 HTTP 目标校验协议、私网地址与主机白名单，降低 SSRF 风险。 |
| 前端开发服务器 CSP | `frontend/vite.config.ts` | 与生产同构的 CSP/HSTS 占位，dev 额外放行 HMR WebSocket 与后端源。 |

## 2. 配置与开关

| 环境变量 | 默认 | 建议 |
| --- | --- | --- |
| `APP_CRYPTO_DB_KEY` | 空 | **生产必填**，至少 32 字节随机值；本地缺失时用内置开发密钥（明文可见，仅限开发）。 |
| `APP_CRYPTO_DB_STRICT` | `false`（prod 默认 `true`） | 字段密文无法解密时是否直接报错。生产默认失败关闭，避免静默降级为占位文本。 |
| `APP_CRYPTO_TRANSPORT_SECRET` | 空 | 多实例部署必须显式配置，否则各实例随机密钥会导致握手跨实例失效；空时回退 `APP_JWT_SECRET`。 |
| `APP_CRYPTO_TRANSPORT_TTL_SECONDS` | `600` | 30–3600 秒，越界自动 Clamp。 |
| `APP_CRYPTO_TRANSPORT_REQUIRED` | `false` | 前后端需成对开启：后端 `true` + 前端 `VITE_TRANSPORT_ENCRYPT=true`。 |
| `APP_CONFIG_MASTER_KEY` | 空 | 使用 `ENC(...)` 配置时必须配置；存在密文但缺少主密钥时启动直接失败，避免带病运行。 |
| `APP_OUTBOUND_ALLOW_PRIVATE` | `true` | 生产建议 `false`，仅放行明确的外部主机。 |
| `APP_OUTBOUND_ALLOWED_HOSTS` | 空 | 逗号分隔主机白名单，配合私网开关使用。 |

生产部署还应在 Nginx/网关启用 TLS，并确认 `Strict-Transport-Security` 只在 HTTPS 场景生效（应用已根据 `request.isSecure()` 自动判断）。

## 3. 兼容性与数据

- 传输加密默认关闭，现有客户端、真实后端联调脚本与 `frontend` 其余请求不受影响；开启后受影响的只是 `@DecryptBody` 标注的写接口。
- 数据库字段加密向后兼容：新写入带 `v1:` 前缀密文，历史明文行读取时按原值返回。需要全量密文化时，可在业务低峰启动一次"读出→加密→回写"的离线任务，本仓库未自动执行。
- 密文字段长度：`message_friend_requests.greeting` 1024、`message_chat_records.content` 8192、`message_teaching_notices.title` 1024 / `content` 8192（H2 `V34`、MySQL `V36`）。Base64+IV+GCM tag 的膨胀已包含在列宽内。
- `ENC(...)` 配置项一旦存在而缺少 `APP_CONFIG_MASTER_KEY`，启动直接失败（Fail-Fast），不会以明文或空值继续运行；字段密文读取失败时是否抛错由 `APP_CRYPTO_DB_STRICT` 控制（prod 默认 `true`）。

## 4. 已知边界

- 浏览器端加密只能提高抓包后的可读性门槛，**不能防御已经入侵页面的 XSS**；XSS 防护仍依赖 CSP、输入校验与依赖治理。
- 数据库字段加密密钥与 `APP_CRYPTO_DB_KEY` 同源，运维需配合密钥管理与轮换（本实现未内置历史密钥轮换）。
- `Sec-Fetch-Site`、`Origin` 全量校验与封禁策略未在本轮实现；接口仍以 CSRF、认证状态与数据归属校验为主要防线。
- 出站白名单默认放行私网，是为了本地模型/搜索服务可用；生产必须显式关闭并配置主机白名单。

## 5. 验证

- 后端：`mvn -Dtest="FieldCipherTests,TransportCipherTests,SecurityTransportIntegrationTests,MessagingIntegrationTests" test`，覆盖密文落库/明文出站、握手、加密登录、令牌缺失/篡改/过期、2MB 限制与安全响应头。
- 前端：`npm run test`（`tests/unit/transport-crypto.test.ts` 覆盖 WebCrypto 加解密与信封校验）、`npm run typecheck`、`npm run build`。
- 手工：登录后访问 `GET /api/v1/security/handshake` 观察 `Cache-Control: no-store`；任意响应检查安全头；上传超限文件验证 413。