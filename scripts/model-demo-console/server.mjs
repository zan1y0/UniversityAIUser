// 模型效果演示控制台：本地静态页 + 反向代理，避免 CORS 和外网 CDN 依赖。
// 启动：node scripts/model-demo-console/server.mjs
// 访问：http://127.0.0.1:5180/
//
// 代理规则：
//   /api/**   → 后端 8081（业务链路，带会话 Cookie）
//   /v1/**    → 模型服务 8100（模型直连）
//   /health   → 模型服务 8100

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.DEMO_PORT || 5180);
const API_TARGET = { host: '127.0.0.1', port: Number(process.env.API_PORT || 8081) };
// 本机 8000 可能被其他项目占用，模型服务端口可通过 MODEL_PORT 覆盖。
const MODEL_TARGET = { host: '127.0.0.1', port: Number(process.env.MODEL_PORT || 8100) };
const HOP_BY_HOP = new Set([
  'connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
  'te', 'trailer', 'transfer-encoding', 'upgrade', 'host',
]);

// H2 和真实 MySQL 的知识点 ID 不同，页面里的常量由这里注入，换库只改环境变量。
const CONSOLE_SUBJECT_ID = process.env.CONSOLE_SUBJECT_ID || '30000000-0000-4000-8000-000000000001';
const CONSOLE_KNOWLEDGE_ID = process.env.CONSOLE_KNOWLEDGE_ID || '40000000-0000-4000-8000-000000000001';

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
  // Origin/Referer 直接透传，不改写：后端白名单由 start-demo.ps1 注入，
  // 同时放行前端端口和本控制台端口；写死成 5174 会在跑 MySQL 档（5176）时被判 403。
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
    const type = MIME[path.extname(file)] || 'application/octet-stream';
    if (path.extname(file) === '.html') {
      const html = buf
        .toString('utf8')
        .replaceAll('__CONSOLE_SUBJECT_ID__', CONSOLE_SUBJECT_ID)
        .replaceAll('__CONSOLE_KNOWLEDGE_ID__', CONSOLE_KNOWLEDGE_ID)
        .replaceAll('__CONSOLE_API_PORT__', String(API_TARGET.port))
        .replaceAll('__CONSOLE_MODEL_PORT__', String(MODEL_TARGET.port));
      res.writeHead(200, { 'Content-Type': type });
      res.end(html);
      return;
    }
    res.writeHead(200, { 'Content-Type': type });
    res.end(buf);
  });
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`模型效果演示台已启动：http://127.0.0.1:${PORT}/`);
  console.log(`  业务接口转发 → http://${API_TARGET.host}:${API_TARGET.port}`);
  console.log(`  模型接口转发 → http://${MODEL_TARGET.host}:${MODEL_TARGET.port}`);
});
