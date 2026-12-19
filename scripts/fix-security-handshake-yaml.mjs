import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

// 修正 openapi.yaml 中握手路径的缩进（paths 下的路径键必须缩进 2 空格），
// 缺失时按根级 components 锚点补齐，并在 components.schemas 前插入握手响应组件。脚本可重复执行。
const root = resolve(import.meta.dirname, '..');
const files = ['contracts/openapi.yaml', 'frontend/contracts/openapi.yaml'];
const pathBlock = `  /api/v1/security/handshake:
    get:
      operationId: securityHandshake
      tags:
      - 00 通用技术接口
      summary: 获取请求传输加密握手令牌
      description: 下发短时效握手令牌与 AES-256-GCM 密钥；写请求可用 X-Crypto 与 X-Crypto-Token 请求头把 JSON 请求体整体加密为 data 信封，令牌同时作为附加认证数据绑定密文。该接口不返回用户数据，登录前即可调用；令牌过期后重新握手即可，响应禁止缓存。
      security: []
      parameters: []
      responses:
        '200':
          description: 获取握手令牌成功
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/ResponseHandshake'
              example:
                code: OK
                message: 操作成功
                data:
                  token: example-token
                  key: example-key
                  algorithm: AES-256-GCM
                  ttlSeconds: 600
                traceId: example-value
          headers:
            Cache-Control:
              description: 固定为 no-store，避免令牌被中间层缓存
              schema:
                type: string
                const: no-store
        '400':
          description: INVALID_REQUEST
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Error400'
              example:
                code: INVALID_REQUEST
                message: example-value
                data: null
                traceId: example-value
                details: []
`;

const schemaBlock = `    SecurityHandshake:
      type: object
      properties:
        token:
          type: string
          minLength: 1
          maxLength: 128
          description: 短时效握手令牌；过期后请求解密会返回 400，需要重新握手
          example: example-token
        key:
          type: string
          minLength: 1
          maxLength: 128
          description: Base64URL 编码的 32 字节 AES-256-GCM 密钥，只保存在内存中
          example: example-key
        algorithm:
          type: string
          const: AES-256-GCM
        ttlSeconds:
          type: integer
          minimum: 30
          maximum: 3600
          description: 令牌有效期（秒），默认 600
          example: 600
      required:
      - token
      - key
      - algorithm
      - ttlSeconds
      additionalProperties: false
    ResponseHandshake:
      type: object
      properties:
        code:
          type: string
          const: OK
        message:
          type: string
          minLength: 1
          maxLength: 200
          description: 文本
        data:
          $ref: '#/components/schemas/SecurityHandshake'
        traceId:
          type: string
          minLength: 1
          maxLength: 64
          description: 文本
      required:
      - code
      - message
      - data
      - traceId
      additionalProperties: false
`;

for (const relative of files) {
  const file = resolve(root, relative);
  let text = readFileSync(file, 'utf8');
  // 已经写入但缩进错误的旧块先修正。
  text = text.replace('\n/api/v1/security/handshake:\n    get:', '\n  /api/v1/security/handshake:\n    get:');
  if (!text.includes('  /api/v1/security/handshake:\n')) {
    const anchor = '\ncomponents:\n  securitySchemes:';
    if (text.split(anchor).length !== 2) throw new Error(`${relative} 中根级 components 锚点不唯一`);
    text = text.replace(anchor, '\n' + pathBlock + 'components:\n  securitySchemes:');
  }
  if (!text.includes('    SecurityHandshake:\n')) {
    const anchor = '    Response001:\n';
    if (text.split(anchor).length !== 2) throw new Error(`${relative} 中 Response001 锚点不唯一`);
    text = text.replace(anchor, schemaBlock + anchor);
  }
  writeFileSync(file, text, 'utf8');
  console.log(`${relative}: pathIndentOk=${/^  \/api\/v1\/security\/handshake:$/m.test(text)} schemas=${text.includes('    ResponseHandshake:\n')} versionOk=${text.includes('version: 1.11.0-unified-contract')}`);
}