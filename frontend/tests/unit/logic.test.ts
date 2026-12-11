import { describe, expect, it } from 'vitest';
import { unwrapResult } from '../../src/api/client';
import { parseDemoState } from '../../src/stores/study';

describe('后端 Result 边界', () => {
  it('拒绝尚未实现接口返回的空成功结果', () => {
    expect(() =>
      unwrapResult({ code: 'OK', message: 'success', data: null, traceId: 'trace-test' }),
    ).toThrow('后端尚未返回业务数据');
  });
  it('业务错误不能作为成功读取', () => {
    expect(() =>
      unwrapResult({
        code: 'VALIDATION_FAILED',
        message: '参数错误',
        data: null,
        traceId: 'trace-test',
      }),
    ).toThrow('参数错误');
  });
  it('只接受冻结的正式契约，不再兼容数字错误码', () => {
    expect(() => unwrapResult({ code: 200, data: '文本' })).toThrow('接口约定');
    expect(unwrapResult({ code: 'OK', message: 'ok', traceId: 'trace-test', data: [] })).toEqual(
      [],
    );
  });
});

describe('本地学习进度恢复', () => {
  it('损坏 JSON 与非法嵌套条目都回退为空状态，不导致页面崩溃', () => {
    expect(parseDemoState('{bad').events).toEqual([]);
    const base = parseDemoState(null);
    expect(parseDemoState(JSON.stringify({ ...base, events: [null] })).events).toEqual([]);
    expect(
      parseDemoState(
        JSON.stringify({
          ...base,
          exam: { id: 'e', questionIds: ['q1'], answers: {}, startedAt: 1, durationSeconds: -1 },
        }),
      ).exam,
    ).toBeNull();
  });
});
