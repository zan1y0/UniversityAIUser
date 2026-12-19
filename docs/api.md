# 接口与契约

HTTP 入口为 `/api/v1`，控制器位于 `backend/src/main/java/com/kaoyan/ai/controller/`，认证授权、CSRF 与安全响应头位于 `security/`，传输加密解析位于 `web/crypto/`。本次加固不改变既有请求路径、字段和业务实现。

- 根契约：[openapi.json](../contracts/openapi.json)、[openapi.yaml](../contracts/openapi.yaml)。
- 请求集合：[apifox/](../apifox/)。
- 前端 API 封装及生成类型：`frontend/src/api/`。
- 后端契约副本：`backend/src/main/resources/contract/`、`static/contract/`。

根目录运行 `python scripts/sync-contract.py --check` 检查路由与副本，依赖使用 `python -m pip install -r scripts/requirements-contract.txt` 安装；前端运行 `npm run contract:generate` 生成类型（无需 Python，Node 直接读取根契约）。

当前主契约为 `1.11.0-unified-contract`，覆盖 189 个接口。推荐、题目偏好和行为采集已合并到根契约，作答元数据及推荐响应字段与实现对齐；前后端 JSON/YAML 副本与生成类型均由根契约同步。推荐查询保持 `op144`，教学附件下载使用 `op907`，HTTP 路径保持不变。

分片上传新增五个操作：创建会话 `op908`（`POST /api/v1/files/uploads`）、上传分片 `op909`（`PUT /api/v1/files/uploads/{uploadId}/parts/{index}`）、查询进度 `op910`（`GET /api/v1/files/uploads/{uploadId}`）、合并分片 `op911`（`POST /api/v1/files/uploads/{uploadId}/complete`）、取消会话 `op912`（`DELETE /api/v1/files/uploads/{uploadId}`）。单文件上限 300 MiB，分片 1–8 MiB，最多 300 片，会话 24 小时过期。

生成器直接读取根契约，CI 校验路由、副本及前端元数据，防止各自维护产生漂移。修复验证见 [迁移记录](monorepo-migration.md)。

联调先获取 `GET /api/v1/session/csrf`，写请求携带 `X-CSRF-Token` 以及认证流程需要的 cookie。具体权限和字段以控制器、契约及保留的专题说明为依据。

## 传输加密（可选，默认关闭）

除 TLS 外，接口支持应用层请求体加密：

1. `GET /api/v1/security/handshake` 获取一次性握手令牌与派生密钥：
   `{"code":"OK","data":{"token":"...","key":"...","algorithm":"AES-256-GCM","ttlSeconds":600},"traceId":"..."}`。
   响应带 `Cache-Control: no-store`；`token` 只含随机盐与过期时间（默认 600 秒），`key` 由服务端主密钥与令牌经 HKDF 派生，服务端不保存。
2. 浏览器用 `key` 对 JSON 明文做 AES-256-GCM 加密（随机 12 字节 IV，AAD 为 `token`），提交：
   ```http
   POST /api/v1/auth/login
   X-Crypto: AES-256-GCM
   X-Crypto-Token: <token>
   Content-Type: application/json

   {"data": "<Base64(IV||ciphertext||tag)>"}
   ```
3. 服务端重新派生密钥、校验令牌未过期、解密并校验 JSON；信封缺少 `data`、算法不支持、令牌缺失/过期/与密文不匹配统一返回 `400 INVALID_REQUEST`；请求体超过 2 MiB 返回 `413 PAYLOAD_TOO_LARGE`。

受保护入口为所有 `@DecryptBody` 写接口（注册、登录、工作区、验证码、重置、邀请、激活、修改登录名、修改密码）。`APP_CRYPTO_TRANSPORT_REQUIRED=true` 时缺少 `X-Crypto` 返回 `400 SECURE_CHANNEL_REQUIRED`；默认关闭以兼容现有客户端与真实后端测试。前端 `VITE_TRANSPORT_ENCRYPT=true` 时自动握手并加密上述写请求，失败重试一次，其余请求保持明文。

## 安全配置项

| 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `APP_CRYPTO_DB_KEY` | 空 | 数据库字段加密主材料（PBKDF2+HKDF 派生 AES-256 密钥）。生产必须配置；本地缺失时使用开发密钥。 |
| `APP_CRYPTO_DB_STRICT` | `false`（prod 默认 `true`） | `true` 时字段密文解密失败直接报错，不降级为占位文本。 |
| `APP_CRYPTO_TRANSPORT_SECRET` | 空 | 传输加密主密钥；空则回退 `APP_JWT_SECRET`，再空则进程内随机生成（多实例部署必须显式配置）。 |
| `APP_CRYPTO_TRANSPORT_TTL_SECONDS` | `600` | 握手令牌有效期，Clamp 到 30–3600 秒。 |
| `APP_CRYPTO_TRANSPORT_REQUIRED` | `false` | 是否强制 `@DecryptBody` 入口使用加密传输。 |
| `APP_CONFIG_MASTER_KEY` | 空 | 启动时解密 `ENC(...)` 配置值的密钥，未配置则保留字面量并在使用处报错。 |
| `APP_OUTBOUND_ALLOW_PRIVATE` | `true` | 出站 HTTP 客户端是否允许私网地址（本地默认允许，生产建议关闭）。 |
| `APP_OUTBOUND_ALLOWED_HOSTS` | 空 | 出站白名单（逗号分隔），与私网开关共同校验模型/搜索网关目标。 |

响应安全头由 `SecurityHeaderFilter` 统一追加：`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: no-referrer`、`Permissions-Policy`、`Cross-Origin-Opener-Policy`、`Cross-Origin-Resource-Policy`、`Content-Security-Policy`（文档页与 API 使用不同策略）；仅 HTTPS 请求追加 `Strict-Transport-Security`。上传大小由 `spring.servlet.multipart.max-file-size=10MB`/`max-request-size=11MB` 限制，超限映射为 `413 PAYLOAD_TOO_LARGE`。

数据库敏感文本（消息正文、好友申请留言、教学通知标题/正文）以 `v1:` 前缀 AES-256-GCM 密文落库，读写由服务层透明加解密；历史明文行按原值读取，无需一次性数据迁移。详见 [安全加固说明](../SECURITY.md)。