/**
 * 把后端集成测试捕获的真实 STOMP 帧复制到前端测试夹具。
 *
 * 生成来源：`backend/src/test/java/com/kaoyan/ai/ChatSocketIntegrationTests.java`
 * 的 `capturedFramesMatchFrontendParserContract`，它把真实收到的帧写到 `backend/target/chat-frames-captured.json`。
 * 前端 `tests/unit/chat-protocol-captured.test.ts` 再用实际解析器 `parseInbound` 逐帧验证，
 * 从而避免前后端各自维护静态样例导致协议漂移。
 */
import { copyFileSync, existsSync } from 'node:fs';

const source = new URL('../../backend/target/chat-frames-captured.json', import.meta.url);
const target = new URL('../tests/unit/fixtures/chat-frames.captured.json', import.meta.url);

if (!existsSync(source)) {
  console.error(
    '缺少后端捕获的真实帧：先运行\n' +
      '  cd backend && mvn -o test -Dtest=ChatSocketIntegrationTests#capturedFramesMatchFrontendParserContract\n' +
      `期望文件：${source.pathname}`,
  );
  process.exit(1);
}

copyFileSync(source, target);
console.log(`已复制真实帧到 ${target.pathname}`);
