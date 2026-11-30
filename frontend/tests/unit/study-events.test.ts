import { describe, expect, it, vi } from 'vitest';
import { StudyEventRecorder, studyType } from '../../src/domain/study-events';
import type { StudyEvent } from '../../src/api/generated';

function fixture() {
  let now = Date.parse('2026-11-30T02:00:00Z');
  let sequence = 0;
  const values = new Map<string, string>();
  const storage = {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => {
      values.set(key, value);
    },
  };
  const send = vi
    .fn<(event: StudyEvent, signal: AbortSignal) => Promise<unknown>>()
    .mockResolvedValue({});
  const make = () =>
    new StudyEventRecorder(
      send,
      storage,
      () => now,
      () => `11111111-1111-4111-8111-${String(++sequence).padStart(12, '0')}`,
    );
  return {
    send,
    make,
    advance: (ms: number) => {
      now += ms;
    },
  };
}

describe('学习时长闭环', () => {
  it('学习路由分类，统计、计划及其他页面不计时', () => {
    expect(studyType('/practice')).toBe('practice');
    expect(studyType('/public-courses')).toBe('reading');
    expect(studyType('/exams')).toBe('mockExam');
    for (const path of ['/dashboard', '/planning', '/login']) expect(studyType(path)).toBeNull();
  });

  it('路由切换分段，后台暂停，返回前台继续', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('student', 'reading');
    f.advance(60_000);
    timer.setContext('student', 'practice');
    f.advance(30_000);
    timer.setVisible(false);
    f.advance(300_000);
    timer.setVisible(true);
    f.advance(15_000);
    await timer.flush();
    const events = f.send.mock.calls.map(([event]) => event);
    expect(events.map((e) => e.type)).toEqual(['reading', 'practice', 'practice']);
    expect(events.map((e) => Date.parse(e.endAt) - Date.parse(e.startAt))).toEqual([
      60_000, 30_000, 15_000,
    ]);
    expect(events.every((e) => e.focusSelfReport === null && e.taskId === null)).toBe(true);
  });

  it('休眠和长时间无交互最多计入两分钟，交互后恢复', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('student', 'reading');
    f.advance(3600_000);
    await timer.flush();
    timer.activity();
    f.advance(10_000);
    await timer.flush();
    expect(f.send.mock.calls.map(([e]) => Date.parse(e.endAt) - Date.parse(e.startAt))).toEqual([
      120_000, 10_000,
    ]);
  });

  it('断网保留事件，刷新后用同一幂等键重试，不重复累计', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('student', 'qa');
    f.advance(30_000);
    f.send.mockRejectedValueOnce(new Error('offline'));
    await expect(timer.flush()).rejects.toThrow('offline');
    const event = f.send.mock.calls[0]![0];
    const restored = f.make();
    restored.setContext('student', null);
    await restored.flush();
    expect(f.send.mock.calls[1]![0]).toEqual(event);
    await restored.flush();
    expect(f.send).toHaveBeenCalledTimes(2);
  });

  it('未登录及其他账号不提交之前账号的事件，返回原账号后补交', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('a', 'practice');
    f.advance(20_000);
    timer.setContext(null, null);
    await timer.flush();
    timer.setContext('b', null);
    await timer.flush();
    expect(f.send).not.toHaveBeenCalled();
    timer.setContext('a', null);
    await timer.flush();
    expect(f.send).toHaveBeenCalledTimes(1);
  });

  it('并发刷新只上报一次且零时长不发送', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('student', 'practice');
    await timer.flush();
    expect(f.send).not.toHaveBeenCalled();
    f.advance(30_000);
    await Promise.all([timer.flush(), timer.flush()]);
    expect(f.send).toHaveBeenCalledTimes(1);
  });

  it('频繁交互不会清零不足一秒的累计时间', async () => {
    const f = fixture(),
      timer = f.make();
    timer.setContext('student', 'practice');
    for (let i = 0; i < 100; i++) {
      f.advance(100);
      timer.activity();
    }
    await timer.flush();
    expect(f.send).toHaveBeenCalledTimes(1);
    const event = f.send.mock.calls[0]![0];
    expect(Date.parse(event.endAt) - Date.parse(event.startAt)).toBe(10_000);
  });
});
