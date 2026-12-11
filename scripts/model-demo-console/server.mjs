// 模型效果演示控制台：本地静态页 + 反向代理，避免 CORS 和外网 CDN 依赖。
// 启动：node scripts/model-demo-console/server.mjs
// 访问：http://127.0.0.1:5180/
//
// 代理规则：
//   /api/**   → 后端 8081（业务链路，带会话 Cookie）
//   /v1/**    → 模型服务 8000（模型直连）
//   /health   → 模型服务 8000

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.DEMO_PORT || 5180);
const API_TARGET = { host: '127.0.0.1', port: Number(process.env.API_PORT || 8081) };
// 本机 8000 可能被其他项目占用，模型服务端口可通过 MODEL_PORT 覆盖。
const MODEL_TARGET = { host: '127.0.0.1', port: Number(process.env.MODEL_PORT || 8000) };
const HOP_BY_HOP = new Set([
  'connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
  'te', 'trailer', 'transfer-encoding', 'upgrade', 'host',
]);

function pickTarget(url) {
  if (url.startsWith('/api/')) return API_TARGET;
  if (url.startsWith('/v1/') || url === '/health') return MODEL_TARGET;
  return null;
}

function proxy(req, res, target) {
  const headers = {};
  for (const [k, v] of Object.entries(req.headers)) {
    if (!HOP_BY_HOP.has(k.toLowerCase())) headers[k] = v;
  }
  // 后端按白名单校验 Origin，只放行 5174；控制台跑在 5180，这里改写成白名单内的来源。
  if (target === API_TARGET) {
    headers.origin = 'http://127.0.0.1:5174';
    headers.referer = 'http://127.0.0.1:5174/';
  }
  const upstream = http.request(
    { host: target.host, port: target.port, method: req.method, path: req.url, headers },
    (up) => {
      res.writeHead(up.statusCode || 502, up.headers);
      up.pipe(res);
    },
  );
  upstream.on('error', (err) => {
    res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ error: 'UPSTREAM_UNAVAILABLE', detail: err.message }));
  });
  req.pipe(upstream);
}

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
};

const server = http.createServer((req, res) => {
  const url = (req.url || '/').split('?')[0];
  const target = pickTarget(req.url || '/');
  if (target) return proxy(req, res, target);

  const rel = url === '/' ? 'index.html' : url.replace(/^\/+/, '');
  const file = path.join(HERE, rel);
  if (!file.startsWith(HERE)) {
    res.writeHead(403).end('forbidden');
    return;
  }
  fs.readFile(file, (err, buf) => {
    if (err) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }).end('not found');
      return;
    }
    res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] || 'application/octet-stream' });
    res.end(buf);
  });
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`模型效果演示台已启动：http://127.0.0.1:${PORT}/`);
  console.log(`  业务接口转发 → http://${API_TARGET.host}:${API_TARGET.port}`);
  console.log(`  模型接口转发 → http://${MODEL_TARGET.host}:${MODEL_TARGET.port}`);
});
