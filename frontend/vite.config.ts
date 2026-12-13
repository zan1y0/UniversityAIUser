import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  return {
    plugins: [vue()],
    server: {
      port: 5173,
      strictPort: true,
      watch: {
        // 编辑器/工具的临时目录偶尔被 Windows 锁住，会让 watcher 抛 EBUSY 并退出
        ignored: ['**/*.tmpdir/**', '**/*.tmp'],
      },
      proxy: {
        // 优先级：启动脚本注入的真实环境变量 > .env 文件 > 默认端口。
        // loadEnv 只读 .env 文件，读不到 process.env，所以这里必须自己兜一层，
        // 否则 scripts\start-demo.ps1 传进来的 API_PROXY_TARGET 会被 .env.local 的 8081 盖掉，
        // 5176 上看到的就一直是 H2 种子库，而不是 8082 的真实 MySQL。
        '/api/v1': {
          target:
            process.env.API_PROXY_TARGET || env.API_PROXY_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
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
