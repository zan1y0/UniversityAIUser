import { existsSync, readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { parseInbound } from '../../src/realtime/protocol';

/**
 * 用真实后端帧验证前端解析器：帧由 `ChatSocketIntegrationTests` 实际收取并写入
 * `backend/target/chat-frames-captured.json`，再由 `scripts/copy-chat-frames.mjs` 复制到这里。
 * 双方不再各自维护静态样例：后端结构一旦变化，重新捕获后这里会立即失败。
 */
const captured = new URL('./fixtures/chat-frames.captured.json', import.meta.url);

describe.skipIf(!existsSync(captured))('后端真实帧 → 前端运行时解析器', () => {
  const frames = JSON.parse(readFileSync(captured, 'utf8')) as unknown[];

  it('捕获文件包含正文、ACK、NAK、已读、通知与在线状态', () => {
    const types = frames.map((frame) => (frame as { type?: string }).type);
    for (const expected of ['message', 'ack', 'nak', 'read', 'notice', 'presence']) {
      expect(types).toContain(expected);
    }
  });

  it.each(Array.from({ length: 12 }, (_, index) => index))('第 %i 帧通过 parseInbound 且类别合法', (index) => {
    const frame = frames[index];
    if (!frame) return;
    const parsed = parseInbound(frame);
    expect(parsed, `真实帧无法被解析：${JSON.stringify(frame)}`).not.toBeNull();
    expect(['message', 'ack', 'nak', 'event']).toContain(parsed?.kind);
    if (parsed?.kind === 'message') {
      expect(parsed.person?.id === parsed.message.senderId || parsed.person?.id === parsed.message.recipientId).toBe(true);
    }
  });
});
