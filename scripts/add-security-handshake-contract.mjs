import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { resolve } from 'node:path';

// 一次性（可重入）维护脚本：把「请求传输加密握手」接口写入四份契约 JSON 与校验报告。
// 说明：契约副本按字节保持一致，因此这里用文本插入而不是整体 JSON.stringify，
// 避免 Node 把 "200"/"400" 这类数字键重新排序导致全文件 diff。
const root = resolve(import.meta.dirname, '..');
const VERSION = '1.11.0-unified-contract';
const targets = [
  'contracts/openapi.json',
  'frontend/contracts/openapi.json',
  'backend/src/main/resources/contract/openapi.json',
  'backend/src/main/resources/static/contract/openapi.json',
];
const reportTargets = ['contracts/validation-report.json', 'frontend/contracts/validation-report.json'];

const tag = '00 通用技术接口';
const schemas = {
  SecurityHandshake: {
    type: 'object',
    properties: {
      token: {
        type: 'string',
        minLength: 1,
        maxLength: 128,
        description: '短时效握手令牌；过期后请求解密会返回 400，需要重新握手',
        example: 'example-token',
      },
      key: {
        type: 'string',
        minLength: 1,
        maxLength: 128,
        description: 'Base64URL 编码的 32 字节 AES-256-GCM 密钥，只保存在内存中',
        example: 'example-key',
      },
      algorithm: { type: 'string', const: 'AES-256-GCM' },
      ttlSeconds: {
        type: 'integer',
        minimum: 30,
        maximum: 3600,
        description: '令牌有效期（秒），默认 600',
        example: 600,
      },
    },
    required: ['token', 'key', 'algorithm', 'ttlSeconds'],
    additionalProperties: false,
  },
  ResponseHandshake: {
    type: 'object',
    properties: {
      code: { type: 'string', const: 'OK' },
      message: { type: 'string', minLength: 1, maxLength: 200, description: '文本' },
      data: { $ref: '#/components/schemas/SecurityHandshake' },
      traceId: { type: 'string', minLength: 1, maxLength: 64, description: '文本' },
    },
    required: ['code', 'message', 'data', 'traceId'],
    additionalProperties: false,
  },
};
const pathEntry = {
  get: {
    operationId: 'securityHandshake',
    tags: [tag],
    summary: '获取请求传输加密握手令牌',
    description:
      '下发短时效握手令牌与 AES-256-GCM 密钥。后续写请求可携带 X-Crypto: AES-256-GCM 与 X-Crypto-Token 请求头，'
      + '把 JSON 请求体加密为 {"data":"<Base64(IV||密文||标签)>"}；令牌同时作为附加认证数据（AAD）绑定密文。'
      + '该接口不返回用户数据，登录前即可调用；令牌过期或服务端轮换密钥后重新握手即可。响应禁止缓存。',
    security: [],
    parameters: [],
    responses: {
      200: {
        description: '获取握手令牌成功',
        content: {
          'application/json': {
            schema: { $ref: '#/components/schemas/ResponseHandshake' },
            example: {
              code: 'OK',
              message: '操作成功',
              data: {
                token: 'example-token',
                key: 'example-key',
                algorithm: 'AES-256-GCM',
                ttlSeconds: 600,
              },
              traceId: 'example-value',
            },
          },
        },
        headers: {
          'Cache-Control': {
            description: '固定为 no-store，避免令牌被中间层缓存',
            schema: { type: 'string', const: 'no-store' },
          },
        },
      },
      400: {
        description: 'INVALID_REQUEST',
        content: {
          'application/json': {
            schema: { $ref: '#/components/schemas/Error400' },
            example: {
              code: 'INVALID_REQUEST',
              message: 'example-value',
              data: null,
              traceId: 'example-value',
              details: [],
            },
          },
        },
      },
    },
  },
};

function indentBlock(value, spaces) {
  return JSON.stringify(value, null, 2)
    .split('\n')
    .map((line, index) => (index === 0 ? line : ' '.repeat(spaces) + line))
    .join('\n');
}

function patch(text) {
  if (text.includes('"securityHandshake"')) return { text, changed: false };
  const versioned = text.replace(/"version": "1\.10\.0-unified-contract"/, `"version": "${VERSION}"`);
  if (versioned === text) throw new Error('未找到契约版本号，请检查契约文件结构');
  if (!versioned.includes('    "schemas": {\n')) throw new Error('未找到 schemas 锚点');
  const schemaText = Object.entries(schemas)
    .map(([name, schema]) => `    ${JSON.stringify(name)}: ${indentBlock(schema, 4)}`)
    .join(',\n');
  const withSchemas = versioned.replace('    "schemas": {\n', `    "schemas": {\n${schemaText},\n`);
  // paths 的最后一个条目以 4 空格缩进的 "}" 结束，随后是 2 空格的 paths 闭合与 components。
  // 该锚点在整份契约中唯一；新条目必须插在 paths 内部（缩进 4），否则会变成根级键。
  const anchor = '    }\n  },\n  "components": {';
  if (withSchemas.split(anchor).length !== 2) throw new Error('paths 结束锚点不唯一或不存在');
  const withPath = withSchemas.replace(
    anchor,
    `    },\n    "/api/v1/security/handshake": ${indentBlock(pathEntry, 6)}\n  },\n  "components": {`,
  );
  JSON.parse(withPath); // 插入结果必须仍是合法 JSON，避免留下半截契约
  return { text: withPath, changed: true };
}

let reference;
for (const target of targets) {
  const file = resolve(root, target);
  if (!existsSync(file)) throw new Error(`缺少契约文件：${target}`);
  const original = readFileSync(file, 'utf8');
  const { text, changed } = patch(original);
  if (changed) writeFileSync(file, text, 'utf8');
  if (reference === undefined) reference = text;
  else if (reference !== text) throw new Error(`契约副本不一致：${target}`);
  console.log(`${changed ? 'updated' : 'unchanged'} ${target}`);
}

const spec = JSON.parse(readFileSync(resolve(root, 'contracts/openapi.json'), 'utf8'));
const sha256 = createHash('sha256').update(readFileSync(resolve(root, 'contracts/openapi.json'))).digest('hex');
const moduleOperations = {};
for (const methods of Object.values(spec.paths))
  for (const operation of Object.values(methods)) {
    const operationTag = operation.tags[0];
    moduleOperations[operationTag] = (moduleOperations[operationTag] ?? 0) + 1;
  }
let operations = 0;
for (const methods of Object.values(spec.paths)) operations += Object.keys(methods).length;

for (const target of reportTargets) {
  const file = resolve(root, target);
  const report = JSON.parse(readFileSync(file, 'utf8'));
  report.version = VERSION;
  report.paths = Object.keys(spec.paths).length;
  report.operations = operations;
  report.schemas = Object.keys(spec.components.schemas).length;
  report.sha256 = sha256;
  report.moduleOperations = moduleOperations;
  writeFileSync(file, `${JSON.stringify(report, null, 2)}\n`, 'utf8');
  console.log(`report ${target}: paths=${report.paths} operations=${report.operations} schemas=${report.schemas}`);
}