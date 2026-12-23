import { beforeEach, describe, expect, it } from 'vitest';
import type { Conversation } from '../../src/api/messages';
import {
  advanceCursor,
  emptyLedger,
  findQueued,
  isRetryableCode,
  laterCursor,
  ledgerClear,
  ledgerReceive,
  ledgerSnapshot,
  ledgerTotal,
  mergeFetched,
  mergeMessage,
  peerPerson,
  restoreQueued,
  unconfirmedQueued,
  type Queued,
} from '../../src/realtime/chat-state';

const SELF = 'u-me';

function message(id: number, senderId: string, recipientId: string, content = `m${id}`, clientId = `c-${id}`) {
  return {
    id,
    senderId,
    recipientId,
    clientId,
    content,
    createdAt: `2026-12-11T21:4${id % 10}:00+08:00`,
  };
}

function conversation(id: string, lastId: number, unread = 0): Conversation {
  return {
    id,
    displayName: id,
    content: `old-${lastId}`,
    createdAt: '2026-12-11T20:00:00+08:00',
    lastId,
    unread,
  };
}

describe('消息合并规则（chat-state）', () => {
  let seen: Set<number>;
  beforeEach(() => {
    seen = new Set();
  });

  it('首次收到消息时创建会话，并用与对方一致的展示信息补齐', () => {
    const list: Conversation[] = [];
    const result = mergeMessage(list, seen, message(7, 'u-peer', SELF), {
      self: SELF,
      person: { id: 'u-peer', displayName: '林同学' },
    });
    expect(result.created).toBe(true);
    expect(list).toHaveLength(1);
    expect(list[0]).toMatchObject({ id: 'u-peer', displayName: '林同学', content: 'm7', lastId: 7 });
  });

  it('person 与当前会话对方不一致时不用于命名（发送方不会把本人姓名写进会话）', () => {
    const list: Conversation[] = [];
    mergeMessage(list, seen, message(8, SELF, 'u-peer'), {
      self: SELF,
      person: { id: SELF, displayName: '本人' },
    });
    expect(list[0].displayName).toBe('');
    // 与对方一致时才接受，例如发送方收到“接收者资料”。
    mergeMessage(list, seen, message(9, SELF, 'u-peer'), {
      self: SELF,
      person: { id: 'u-peer', displayName: '林同学' },
    });
    expect(list[0].displayName).toBe('林同学');
    expect(peerPerson({ id: SELF, displayName: '本人' }, 'u-peer')).toBeUndefined();
  });

  it('重复消息按数据库 ID 去重，重复消息不再触发任何合并结果', () => {
    const list = [conversation('u-peer', 9)];
    const first = mergeMessage(list, seen, message(9, 'u-peer', SELF), { self: SELF });
    const again = mergeMessage(list, seen, message(9, 'u-peer', SELF), { self: SELF });
    expect(first.duplicate).toBe(false);
    expect(again.duplicate).toBe(true);
    expect(seen.size).toBe(1);
  });

  it('乱序到达的旧消息不覆盖最新摘要', () => {
    const list = [conversation('u-peer', 12)];
    mergeMessage(list, seen, message(11, 'u-peer', SELF, '旧内容'), { self: SELF });
    expect(list[0].lastId).toBe(12);
    expect(list[0].content).toBe('old-12');
    mergeMessage(list, seen, message(13, 'u-peer', SELF, '新内容'), { self: SELF });
    expect(list[0].lastId).toBe(13);
    expect(list[0].content).toBe('新内容');
  });

  it('合并只负责摘要与去重，未读由账本单独记账', () => {
    const list = [conversation('u-peer', 1, 0)];
    mergeMessage(list, seen, message(2, 'u-peer', SELF), { self: SELF });
    mergeMessage(list, seen, message(3, SELF, 'u-peer'), { self: SELF });
    expect(list[0].unread).toBe(0);
  });
});

describe('未读账本：服务端基数 + 本地增量（chat-state）', () => {
  it('服务端基数可以按游标清零：加载 8 条未读、读到 ID 8 后归零', () => {
    const ledger = emptyLedger();
    ledgerSnapshot(ledger, 'u-peer', 8, 8);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(8);
    expect(ledgerClear(ledger, 'u-peer', 8).remainingBase).toBe(0);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(0);
  });

  it('只读到基数中间时保留基数，等待对账而不是猜测剩余条数', () => {
    const ledger = emptyLedger();
    ledgerSnapshot(ledger, 'u-peer', 8, 8);
    const result = ledgerClear(ledger, 'u-peer', 5);
    expect(result.remainingBase).toBe(8);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(8);
  });

  it('实时增量与基数不重复：基数已包含的消息不再计数', () => {
    const ledger = emptyLedger();
    ledgerSnapshot(ledger, 'u-peer', 8, 10);
    expect(ledgerReceive(ledger, 'u-peer', 9, 0)).toBe(false);
    expect(ledgerReceive(ledger, 'u-peer', 11, 0)).toBe(true);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(9);
  });

  it('快照替换基数时丢掉已被基数覆盖的本地增量', () => {
    const ledger = emptyLedger();
    ledgerReceive(ledger, 'u-peer', 9, 0);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(1);
    ledgerSnapshot(ledger, 'u-peer', 9, 9);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(9);
    expect(ledgerClear(ledger, 'u-peer', 9).remainingBase).toBe(0);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(0);
  });

  it('已读游标先到：ID 10 已读时迟到的 ID 10 不再计未读，ID 11 才计', () => {
    const ledger = emptyLedger();
    expect(ledgerReceive(ledger, 'u-peer', 10, 10)).toBe(false);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(0);
    expect(ledgerReceive(ledger, 'u-peer', 11, 10)).toBe(true);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(1);
  });

  it('重复实时消息不会重复计数', () => {
    const ledger = emptyLedger();
    expect(ledgerReceive(ledger, 'u-peer', 7, 0)).toBe(true);
    expect(ledgerReceive(ledger, 'u-peer', 7, 0)).toBe(false);
    expect(ledgerTotal(ledger, 'u-peer')).toBe(1);
  });

  it('不同会话的未读互不影响', () => {
    const ledger = emptyLedger();
    ledgerSnapshot(ledger, 'u-a', 2, 4);
    ledgerReceive(ledger, 'u-b', 3, 0);
    expect(ledgerTotal(ledger, 'u-a')).toBe(2);
    expect(ledgerTotal(ledger, 'u-b')).toBe(1);
    ledgerClear(ledger, 'u-a', 4);
    expect(ledgerTotal(ledger, 'u-a')).toBe(0);
    expect(ledgerTotal(ledger, 'u-b')).toBe(1);
  });
});

describe('阅读游标（chat-state）', () => {
  it('本人游标单调递增：旧事件、重复事件不得回退', () => {
    const cursors = new Map<string, number>();
    expect(advanceCursor(cursors, 'u-peer', 10)).toBe(true);
    expect(advanceCursor(cursors, 'u-peer', 9)).toBe(false);
    expect(advanceCursor(cursors, 'u-peer', 10)).toBe(false);
    expect(advanceCursor(cursors, 'u-peer', 11)).toBe(true);
    expect(cursors.get('u-peer')).toBe(11);
    expect(advanceCursor(cursors, 'u-peer', 0)).toBe(false);
  });

  it('历史查询返回的对方已读位置只能前进，不能回退实时事件推进过的游标', () => {
    expect(laterCursor(0, 12)).toBe(12);
    expect(laterCursor(12, 8)).toBe(12);
    expect(laterCursor(12, 12)).toBe(12);
    expect(laterCursor(12, null)).toBe(12);
    expect(laterCursor(12, undefined)).toBe(12);
  });
});

describe('REST 会话查询与实时数据交错（chat-state）', () => {
  it('查询期间本地变化过的会话保留本地未读并返回待对账，其余只合并摘要', () => {
    const list = [conversation('u-new', 5, 2), conversation('u-idle', 4, 0)];
    const stale = mergeFetched(
      list,
      [
        { ...conversation('u-new', 5, 0), displayName: '新同学' },
        { ...conversation('u-idle', 9, 3), content: '来自服务端' },
      ],
      (peerId) => peerId === 'u-new',
    );
    expect(stale).toEqual(['u-new']);
    // 未读由调用方结合账本写入，纯函数不再直接覆盖。
    expect(list.find((c) => c.id === 'u-new')?.unread).toBe(2);
    expect(list.find((c) => c.id === 'u-new')?.displayName).toBe('新同学');
    expect(list.find((c) => c.id === 'u-idle')?.lastId).toBe(9);
    expect(list.find((c) => c.id === 'u-idle')?.content).toBe('来自服务端');
  });

  it('摘要按 lastId 单调合并，旧查询结果不覆盖更新的正文', () => {
    const list = [conversation('u-peer', 12)];
    mergeFetched(list, [{ ...conversation('u-peer', 9), content: '旧' }], () => false);
    expect(list[0].lastId).toBe(12);
    expect(list[0].content).toBe('old-12');
  });

  it('服务端已不存在的非过期会话会被移除，查询期间本地变化的会话保留待对账', () => {
    const list = [conversation('u-deleted', 5), conversation('u-live', 8)];
    const stale = mergeFetched(list, [], (peerId) => peerId === 'u-live');
    expect(list.map((item) => item.id)).toEqual(['u-live']);
    expect(stale).toEqual(['u-live']);
  });
});

describe('待发队列（chat-state）', () => {
  it('匹配要求发送者是本人，避免不同账号相同 clientId 误合并', () => {
    const queue: Queued[] = [{ clientId: 'same', peer: 'u-peer', content: 'x', createdAt: 1, state: 'sending' }];
    expect(findQueued(queue, 'same', 'u-other', SELF)).toBeUndefined();
    expect(findQueued(queue, 'same', SELF, SELF)?.clientId).toBe('same');
  });

  it('待发去重按“发送者 + clientId”：不同发送者的相同 clientId 不会被历史屏蔽', () => {
    const queue: Queued[] = [
      { clientId: 'same', peer: 'u-peer', content: 'x', createdAt: 1, state: 'sending' },
      { clientId: 'mine', peer: 'u-peer', content: 'y', createdAt: 1, state: 'sending' },
    ];
    const history = [
      { senderId: SELF, clientId: 'mine' },
      { senderId: 'u-peer', clientId: 'same' },
    ];
    expect(unconfirmedQueued(queue, history, 'u-peer', SELF).map((q) => q.clientId)).toEqual(['same']);
    expect(unconfirmedQueued(queue, history, null, SELF)).toEqual([]);
  });

  it('恢复待发队列：sending 转为可重试 failed，保留原 clientId，过期条目丢弃', () => {
    const now = Date.parse('2026-12-12T08:00:00+08:00');
    const raw = JSON.stringify([
      { clientId: 'a', peer: 'u1', content: 'x', createdAt: now - 1000, state: 'sending' },
      { clientId: 'b', peer: 'u2', content: 'y', createdAt: now - 1000, state: 'failed' },
      { clientId: 'c', peer: 'u3', content: 'z', createdAt: now - 48 * 60 * 60 * 1000, state: 'sending' },
    ]);
    const restored = restoreQueued(raw, now);
    expect(restored.map((q) => q.clientId)).toEqual(['a', 'b']);
    expect(restored[0].state).toBe('failed');
    expect(restored[0].retryable).toBe(true);
    expect(restored[0].error).toContain('未确认');
  });

  it('恢复待发队列：损坏数据不影响启动', () => {
    expect(restoreQueued('not-json', Date.now())).toEqual([]);
    expect(restoreQueued(null, Date.now())).toEqual([]);
  });

  it('可重试错误与业务拒绝区分', () => {
    expect(isRetryableCode('INTERNAL_ERROR')).toBe(true);
    expect(isRetryableCode('UNAUTHENTICATED')).toBe(true);
    expect(isRetryableCode('NOT_FRIENDS')).toBe(false);
    expect(isRetryableCode('VALIDATION_FAILED')).toBe(false);
    expect(isRetryableCode('IDEMPOTENCY_CONFLICT')).toBe(false);
  });
});
