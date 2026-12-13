import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { insertChatMessage, mergeChatHistory, sameChatMessage } from '../../src/realtime/chat-state';
import type { ChatMessage } from '../../src/api/messages';

/**
 * 正文列表合并规则测试。
 * 页面 `MessagesView.vue` 直接调用这里的 `insertChatMessage` / `mergeChatHistory`，
 * 因此覆盖的是页面实际使用的处理逻辑，而不是另一份等价实现。
 */

function message(
  id: number,
  senderId: string,
  clientId: string,
  content = `m${id}`,
  recipientId = 'u-peer',
): ChatMessage {
  return { id, senderId, recipientId, clientId, content, createdAt: `2026-12-11T21:00:0${id % 10}+08:00` };
}

describe('正文列表合并（chat-state）', () => {
  it('不同发送者、相同 clientId、不同数据库 ID：两条正文都保留', () => {
    const list: ChatMessage[] = [];
    const mine = message(1, 'u-a', 'shared-client-id');
    const peer = message(2, 'u-b', 'shared-client-id');
    expect(insertChatMessage(list, mine)).toBe(true);
    // 数据库幂等约束是 (sender_id, client_id)，不同发送者可以复用 clientId，不能当成同一条。
    expect(insertChatMessage(list, peer)).toBe(true);
    expect(list.map((item) => item.id)).toEqual([1, 2]);
    expect(sameChatMessage(mine, peer)).toBe(false);
  });

  it('相同数据库 ID 的重复推送只保留一条', () => {
    const list = [message(7, 'u-a', 'c-7')];
    const again = message(7, 'u-a', 'c-7', '重复推送');
    expect(insertChatMessage(list, again)).toBe(false);
    expect(list).toHaveLength(1);
    expect(list[0].content).toBe('m7');
  });

  it('同一发送者、相同 clientId 的重试回显不重复展示', () => {
    const list = [message(9, 'u-a', 'c-9')];
    // 幂等重试可能带回同一条记录（同 ID），也可能被历史/实时各推一次；两种都不能重复。
    expect(insertChatMessage(list, message(9, 'u-a', 'c-9'))).toBe(false);
    expect(insertChatMessage(list, message(9, 'u-a', 'c-9', '重试正文'))).toBe(false);
    expect(list).toHaveLength(1);
  });

  it('实时正文与历史查询交错：不丢失、不重复、按数据库 ID 排序', () => {
    const list: ChatMessage[] = [];
    // 实时先到一条较新的正文（历史查询仍在途中）。
    insertChatMessage(list, message(5, 'u-peer', 'c-5'));
    // 历史第一页返回 3、4、5：5 已存在，只补 3、4。
    expect(mergeChatHistory(list, [message(3, 'u-peer', 'c-3'), message(4, 'u-peer', 'c-4'), message(5, 'u-peer', 'c-5')])).toBe(2);
    expect(list.map((item) => item.id)).toEqual([3, 4, 5]);
    // 历史响应期间又来一条实时正文，随后返回的旧分页不能把它覆盖掉。
    insertChatMessage(list, message(6, 'u-peer', 'c-6'));
    expect(mergeChatHistory(list, [message(3, 'u-peer', 'c-3'), message(4, 'u-peer', 'c-4')])).toBe(0);
    expect(list.map((item) => item.id)).toEqual([3, 4, 5, 6]);
    expect(list.at(-1)?.content).toBe('m6');
  });

  it('乱序合并后按数据库 ID 升序，重复历史不会重复计数', () => {
    const list = [message(10, 'u-peer', 'c-10')];
    const added = mergeChatHistory(list, [message(8, 'u-peer', 'c-8'), message(10, 'u-peer', 'c-10')]);
    expect(added).toBe(1);
    expect(list.map((item) => item.id)).toEqual([8, 10]);
  });
});

describe('页面正文去重接线（MessagesView）', () => {
  const source = readFileSync(new URL('../../src/views/MessagesView.vue', import.meta.url), 'utf8');

  it('页面使用共享合并函数处理实时正文与历史分页', () => {
    expect(source).toContain('insertChatMessage(history.value, message)');
    expect(source).toContain('mergeChatHistory(history.value, result.items)');
  });

  it('页面不再按裸 clientId 去重（不同发送者可复用 clientId）', () => {
    expect(source).not.toMatch(/m\.clientId\s*===\s*message\.clientId/);
    expect(source).not.toMatch(/\.some\([^)]*clientId\s*===\s*message\.clientId/);
  });
});
