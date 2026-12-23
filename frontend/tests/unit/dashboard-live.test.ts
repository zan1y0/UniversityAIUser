import { describe, expect, it } from 'vitest';
import { classifyEventStream, heartbeatExpired, liveStatusText } from '../../src/realtime/live-health';

describe('看板实时连接健康判定', () => {
  it('心跳超过阈值判为断流，未收到心跳时不误判', () => {
    const now = 100_000;
    expect(heartbeatExpired(0, now)).toBe(false);
    expect(heartbeatExpired(now - 30_000, now)).toBe(false);
    expect(heartbeatExpired(now - 36_000, now)).toBe(true);
  });

  it('代理返回 2xx 但不是事件流时判为假连接', () => {
    expect(classifyEventStream(true, 'text/event-stream;charset=UTF-8')).toBe('stream');
    expect(classifyEventStream(true, 'text/html')).toBe('blocked');
    expect(classifyEventStream(true, null)).toBe('blocked');
    expect(classifyEventStream(false, 'text/event-stream')).toBe('stream');
    expect(classifyEventStream(false, 'application/json')).toBe('unknown');
  });

  it('不同连接状态给出明确的界面文案', () => {
    expect(liveStatusText('online', false)).toBe('实时连接正常');
    expect(liveStatusText('reconnecting', true)).toContain('正在重连');
    expect(liveStatusText('blocked', true)).toContain('代理拦截');
    expect(liveStatusText('idle', false)).toContain('正在建立');
  });
});