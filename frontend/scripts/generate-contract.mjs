import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// 从 contracts/openapi.json 生成前端类型与运行时契约数据。
// 与 scripts/generate-contract.py 输出逐字节一致；改用 Node 以避免依赖本机 python。
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const spec = JSON.parse(readFileSync(resolve(root, '../contracts/openapi.json'), 'utf8'));
const schemas = spec.components.schemas;

function ts(schema) {
  if ('$ref' in schema) return schema.$ref.split('/').at(-1);
  if ('const' in schema) return JSON.stringify(schema.const);
  if ('enum' in schema) return schema.enum.map((value) => JSON.stringify(value)).join(' | ');
  if ('oneOf' in schema) return schema.oneOf.map((item) => `(${ts(item)})`).join(' | ');
  if ('anyOf' in schema && schema.type !== 'object')
    return schema.anyOf.map((item) => `(${ts(item)})`).join(' | ');
  const type = schema.type;
  if (Array.isArray(type)) return type.map((item) => ts({ ...schema, type: item })).join(' | ');
  if (type === 'object')
    return `{ ${Object.entries(schema.properties ?? {})
      .map(
        ([key, value]) =>
          `${JSON.stringify(key)}${(schema.required ?? []).includes(key) ? '' : '?'}: ${ts(value)}`,
      )
      .join('; ')} }`;
  if (type === 'array') return `(${ts(schema.items)})[]`;
  return (
    { string: 'string', integer: 'number', number: 'number', boolean: 'boolean', null: 'null' }[type] ??
    'unknown'
  );
}

const lines = [
  '// 从 contracts/openapi.json 生成；禁止手工修改。',
  `export const CONTRACT_VERSION = ${JSON.stringify(spec.info.version)};`,
];
for (const [name, schema] of Object.entries(schemas)) lines.push(`export type ${name} = ${ts(schema)};`);
const operations = {};
const definitions = [];
for (const [path, methods] of Object.entries(spec.paths)) {
  for (const [method, operation] of Object.entries(methods)) {
    const parameters = operation.parameters ?? [];
    const bodyContent = operation.requestBody?.content ?? {};
    const response = Object.entries(operation.responses).find(([code]) => code.startsWith('2'))?.[1] ?? {};
    const media = response.content?.['application/json'] ?? {};
    let output = 'undefined';
    if (media && media.schema?.$ref) {
      const responseSchema = schemas[media.schema.$ref.split('/').at(-1)];
      output =
        responseSchema.properties && 'data' in responseSchema.properties
          ? ts(responseSchema.properties.data)
          : 'unknown';
    } else if (Object.keys(media).length > 0) output = 'unknown';
    else if (path.endsWith('/events')) output = 'EventPayload';
    else if (Object.values(response.content ?? {}).some((item) => item.schema?.format === 'binary'))
      output = 'Blob';
    const properties = {};
    for (const where of ['path', 'query']) {
      const list = parameters.filter((parameter) => parameter.in === where);
      if (list.length)
        properties[where] = ts({
          type: 'object',
          properties: Object.fromEntries(list.map((parameter) => [parameter.name, parameter.schema])),
          required: list.filter((parameter) => parameter.required).map((parameter) => parameter.name),
        });
    }
    if (Object.keys(bodyContent).length)
      properties.body = 'multipart/form-data' in bodyContent
        ? 'FormData'
        : ts(Object.values(bodyContent)[0].schema);
    const optional = (key) =>
      key === 'path' || key === 'body' || parameters.some((parameter) => parameter.in === 'query' && parameter.required)
        ? ''
        : '?';
    const input = `{ ${Object.entries(properties)
      .map(([key, value]) => `${key}${optional(key)}: ${value}`)
      .join('; ')} }`;
    definitions.push(`  ${operation.operationId}: { input: ${input}; output: ${output} };`);
    operations[operation.operationId] = {
      path,
      method: method.toUpperCase(),
      title: operation.summary ?? null,
      tag: operation.tags[0],
      description: operation.description ?? null,
      parameters,
      body: Object.keys(bodyContent).length ? Object.values(bodyContent)[0].schema : null,
      multipart: 'multipart/form-data' in bodyContent,
      response: media.schema ?? null,
      status: Number(Object.keys(operation.responses).find((code) => code.startsWith('2'))),
      idempotent: parameters.some((parameter) => parameter.name === 'Idempotency-Key'),
    };
  }
}
lines.push('export interface Operations {', ...definitions, '}');

writeFileSync(resolve(root, 'src/api/generated.ts'), `${lines.join('\n')}\n`, 'utf8');
writeFileSync(
  resolve(root, 'src/api/contract-data.json'),
  JSON.stringify({ version: spec.info.version, schemas, operations }),
  'utf8',
);
console.log(
  `Generated ${Object.keys(operations).length} typed operations and ${Object.keys(schemas).length} schemas`,
);