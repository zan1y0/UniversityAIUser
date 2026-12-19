import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  return {
    plugins: [vue()],
    server: {
      port: 5173,
      strictPort: true,
      // 开发态安全响应头：Nginx 只在生产形态下发（frontend/deploy/nginx.conf），
      // 这里补齐同源策略的等价集合，避免本地安全扫描把"开发服务器没有头"误报成漏洞。
      // 与生产唯一的差别是 style-src 必须放开 'unsafe-inline'（Vue SFC 样式在 dev 下由
      // <style> 动态注入）以及 ws 连接（HMR）；不带通配端口与 unsafe-eval。
      headers: {
        'Content-Security-Policy': [
          "default-src 'self'",
          "script-src 'self'",
          "style-src 'self' 'unsafe-inline'",
          "img-src 'self' data: blob:",
          "font-src 'self' data:",
          "connect-src 'self' ws://127.0.0.1:5173 ws://localhost:5173 http://127.0.0.1:8080 http://localhost:8080",
          "media-src 'self' data: blob:",
          "worker-src 'self' blob:",
          "object-src 'none'",
          "base-uri 'self'",
          "form-action 'self'",
          "frame-ancestors 'none'",
        ].join('; '),
        'X-Frame-Options': 'DENY',
        'X-Content-Type-Options': 'nosniff',
        'Referrer-Policy': 'strict-origin-when-cross-origin',
      },
      watch: {
        // 编辑器/工具的临时目录偶尔被 Windows 锁住，会让 watcher 抛 EBUSY 并退出
        // Playwright 会把截图/追踪写进 test-results，若被 watcher 捕获会触发整页 HMR 刷新从而打断 e2e
        ignored: ['**/*.tmpdir/**', '**/*.tmp', '**/test-results/**', '**/playwright-report/**'],
      },
      proxy: {
        // ws: true 让 /api/v1/ws 的 Upgrade 请求也转发，开发环境与生产走同一条路径。
        '/api/v1': {
          target: env.API_PROXY_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
          ws: true,
        },
      },
    },
    build: {
      sourcemap: false,
      rollupOptions: {
        output: {
          manualChunks(id) {
            if (id.includes('/node_modules/zrender/')) return 'chart-renderer';
            if (id.includes('/node_modules/echarts/')) return 'chart-engine';
          },
        },
      },
    },
  };
});
