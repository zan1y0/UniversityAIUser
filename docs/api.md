# 接口与契约

HTTP 入口为 `/api/v1`，控制器位于 `backend/src/main/java/com/kaoyan/ai/api/controller/`，认证授权与 CSRF 位于 `api/security/`。此次迁移不改变请求路径、字段和业务实现。

- 根契约：[openapi.json](../contracts/openapi.json)、[openapi.yaml](../contracts/openapi.yaml)。
- 请求集合：[apifox/](../apifox/)。
- 前端 API 封装及生成类型：`frontend/src/api/`。
- 后端契约副本：`backend/src/main/resources/contract/`、`static/contract/`。

根目录运行 `python scripts/sync-contract.py --check` 检查路由与副本，依赖使用 `python -m pip install -r scripts/requirements-contract.txt` 安装；前端运行 `npm run contract:generate` 生成类型。

当前主契约为 `1.10.0-unified-contract`，覆盖 173 个接口。推荐、题目偏好和行为采集已合并到根契约，作答元数据及推荐响应字段与实现对齐；前后端 JSON/YAML 副本与生成类型均由根契约同步。推荐查询保持 `op144`，教学附件下载使用 `op907`，HTTP 路径保持不变。生成器直接读取根契约，CI 校验路由、副本及前端元数据，防止各自维护产生漂移。修复验证见 [迁移记录](monorepo-migration.md)。

联调先获取 `GET /api/v1/session/csrf`，写请求携带 `X-CSRF-Token` 以及认证流程需要的 cookie。具体权限和字段以控制器、契约及保留的专题说明为依据。
