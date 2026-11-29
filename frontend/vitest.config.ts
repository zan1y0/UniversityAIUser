/**
 * 职责：规定单元测试的发现范围、运行环境和依赖处理方式。
 * 使用方式：npm test 读取本配置，测试业务纯函数和请求客户端等逻辑。
 */
/**
 * 文件说明：Vitest 单元测试配置，定义测试发现及执行环境。
 */
import { defineConfig } from 'vitest/config';
export default defineConfig({
  test: { include: ['tests/unit/**/*.test.ts'], environment: 'node', maxWorkers: 1 },
});
