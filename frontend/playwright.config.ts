/**
 * 职责：定义浏览器端到端测试、运行设备与页面服务启动条件。
 * 运行关系：可使用已启动的外部页面服务，或按配置自动启动开发服务；各用例控制接口模拟。
 */
/**
 * 文件说明：Playwright 端到端测试配置，定义浏览器、测试目录及页面服务启动方式。
 */
import { defineConfig, devices } from '@playwright/test';
const baseURL = process.env.PLAYWRIGHT_BASE_URL || 'http://127.0.0.1:5173';
export default defineConfig({
  testDir: './tests/e2e',
  fullyParallel: false,
  retries: 0,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'desktop',
      use: { ...devices['Desktop Chrome'], channel: process.env.PLAYWRIGHT_CHANNEL || 'msedge' },
    },
    {
      name: 'mobile',
      use: {
        ...devices['iPhone 13'],
        defaultBrowserType: 'chromium',
        channel: process.env.PLAYWRIGHT_CHANNEL || 'msedge',
      },
    },
  ],
  webServer: process.env.PLAYWRIGHT_EXTERNAL_SERVER
    ? undefined
    : {
        command: `npm run dev -- --port ${new URL(baseURL).port || '5173'}`,
        url: baseURL,
        reuseExistingServer: !process.env.CI,
      },
});
