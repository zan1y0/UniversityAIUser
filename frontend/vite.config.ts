/**
 * 职责：配置 Vue 编译插件、开发服务器接口代理和生产打包方式。
 * 运行关系：开发代理只影响 Vite 开发服务；生产 API 转发由 Nginx 配置负责。
 */
/**
 * 文件说明：Vite 构建及开发服务器配置，注册 Vue 支持并配置开发代理和打包行为。
 */
import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  return {
    plugins: [vue()],
    server: {
      port: 5173,
      strictPort: true,
      proxy: {
        '/api/v1': { target: env.API_PROXY_TARGET || 'http://127.0.0.1:8080', changeOrigin: true },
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
