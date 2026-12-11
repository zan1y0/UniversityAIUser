# 接口与契约

HTTP 入口为 `/api/v1`，控制器位于 `backend/src/main/java/com/kaoyan/ai/api/controller/`，认证授权与 CSRF 位于 `api/security/`。此次迁移不改变请求路径、字段和业务实现。

- 根契约：[openapi.json](../contracts/openapi.json)、[openapi.yaml](../contracts/openapi.yaml)。
- 请求集合：[apifox/](../apifox/)。
- 前端 API 封装及生成类型：`frontend/src/api/`。
- 后端契约副本：`backend/src/main/resources/contract/`、`static/contract/`。

根目录运行 `python scripts/sync-contract.py --check` 检查路由与副本，需要 PyYAML、jsonschema、openapi-spec-validator；前端运行 `npm run contract:generate` 生成类型。

当前分支迁移前已存在路由与契约不一致，桌面前端也有自己的契约快照。此次未为通过测试而修改接口或覆盖生成类型。具体失败见 [迁移记录](monorepo-migration.md)，后续应确认接口语义后统一更新各副本。

联调先获取 `GET /api/v1/session/csrf`，写请求携带 `X-CSRF-Token` 以及认证流程需要的 cookie。具体权限和字段以控制器、契约及保留的专题说明为依据。
