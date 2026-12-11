/**
 * 文件说明：会话刷新及并发请求单元测试，验证访问令牌过期后静默续期、并发共用一次刷新以及登录失效边界。
 */
import { afterEach, expect, it, vi } from 'vitest';
import { clearCsrf, request } from '../../src/api/client';
import { subscribeMessages } from '../../src/api/messages';

/**
 * 构造成功业务响应，供请求和页面测试复用。
 *
 * @param data 接口返回或待转换的业务数据
 */
const ok = (data: unknown) =>
  new Response(JSON.stringify({ code: 'OK', message: 'ok', traceId: 'test', data }));
/**
 * 构造认证已过期响应，触发刷新及登录失效测试。
 */
const expired = () =>
  new Response(JSON.stringify({ code: 'UNAUTHENTICATED', message: 'expired', traceId: 'test' }), {
    status: 401,
  });
/**
 * 构造权限不足响应，验证客户端不会错误地刷新或继续访问。
 */
const forbidden = () =>
  new Response(JSON.stringify({ code: 'FORBIDDEN', message: 'forbidden', traceId: 'test' }), {
    status: 403,
  });
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  clearCsrf();
});

it('访问令牌过期后轮换 Cookie 并重放原请求，续期成功前不通知退出', async () => {
  const events = vi.fn();
  vi.stubGlobal('dispatchEvent', events);
  const fetch = vi
    .fn()
    .mockResolvedValueOnce(expired())
    .mockResolvedValueOnce(expired())
    .mockResolvedValueOnce(ok({ token: 'csrf', headerName: 'X-CSRF-Token' }))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
    .mockResolvedValueOnce(ok({ value: 'private' }));
  vi.stubGlobal('fetch', fetch);
  expect(await request('/profile')).toEqual({ value: 'private' });
  expect(fetch.mock.calls.map((c) => c[0])).toEqual([
    '/api/v1/profile',
    '/api/v1/auth/me',
    '/api/v1/session/csrf',
    '/api/v1/auth/refresh',
    '/api/v1/profile',
  ]);
  expect(fetch.mock.calls[3]![1]).toMatchObject({
    method: 'POST',
    credentials: 'include',
    headers: { 'X-CSRF-Token': 'csrf' },
  });
  expect(events).not.toHaveBeenCalled();
});

it('多个请求共用一次续期，保留写请求的正文和幂等键', async () => {
  let active = false;
  let refreshes = 0;
  const fetch = vi.fn(async (url: string) => {
    if (url.endsWith('/session/csrf')) return ok({ token: 'csrf', headerName: 'X-CSRF-Token' });
    if (url.endsWith('/auth/refresh')) {
      refreshes++;
      active = true;
      return new Response(null, { status: 204 });
    }
    return active ? ok({ saved: true }) : expired();
  });
  vi.stubGlobal('fetch', fetch);
  const options = { method: 'PUT', body: { title: '计划' }, idempotencyKey: 'same-key' };
  await Promise.all([request('/profile', options), request('/plans/one', options)]);
  expect(refreshes).toBe(1);
  const writes = fetch.mock.calls.filter(
    (c) => !String(c[0]).includes('/auth/') && !String(c[0]).endsWith('/csrf'),
  );
  for (const call of writes) {
    const init = (call as unknown as [string, RequestInit])[1];
    expect(init.body).toBe(JSON.stringify(options.body));
    expect(init.headers).toMatchObject({ 'Idempotency-Key': 'same-key' });
  }
});

it('续期失败只通知一次登录失效，不循环续期', async () => {
  const events = vi.fn();
  vi.stubGlobal('dispatchEvent', events);
  const fetch = vi.fn(async (url: string) =>
    url.endsWith('/csrf') ? ok({ token: 'csrf', headerName: 'X-CSRF-Token' }) : expired(),
  );
  vi.stubGlobal('fetch', fetch);
  await expect(request('/profile')).rejects.toMatchObject({ code: 'UNAUTHENTICATED' });
  expect(fetch.mock.calls.filter((c) => c[0].endsWith('/auth/refresh'))).toHaveLength(1);
  expect(events).toHaveBeenCalledTimes(1);
});

it('权限不足与登录失败均不触发续期', async () => {
  vi.stubGlobal('window', { dispatchEvent: vi.fn() });
  const fetch = vi.fn().mockResolvedValueOnce(forbidden());
  vi.stubGlobal('fetch', fetch);
  await expect(request('/admin/users')).rejects.toMatchObject({ code: 'FORBIDDEN' });
  expect(fetch).toHaveBeenCalledTimes(1);
  fetch
    .mockReset()
    .mockResolvedValueOnce(ok({ token: 'csrf', headerName: 'X-CSRF-Token' }))
    .mockResolvedValueOnce(expired());
  await expect(request('/auth/login', { method: 'POST', body: {} })).rejects.toMatchObject({
    status: 401,
  });
  expect(fetch).toHaveBeenCalledTimes(2);
});

it('其他标签页已更新 Cookie 时直接重试，不再次轮换', async () => {
  const lock = vi.fn(async (_name: string, action: () => Promise<void>) => action());
  vi.stubGlobal('navigator', { locks: { request: lock } });
  const fetch = vi
    .fn()
    .mockResolvedValueOnce(expired())
    .mockResolvedValueOnce(ok({ id: 'user' }))
    .mockResolvedValueOnce(ok({ value: 1 }));
  vi.stubGlobal('fetch', fetch);
  expect(await request('/profile')).toEqual({ value: 1 });
  expect(lock).toHaveBeenCalledOnce();
  expect(fetch.mock.calls.some((c) => String(c[0]).endsWith('/auth/refresh'))).toBe(false);
});

it('SSE 断开后先恢复认证再重建连接，关闭组件后停止重连', async () => {
  vi.useFakeTimers();
  /**
   * 测试用 SSE 事件源，模拟连接、事件回调及关闭行为。
   */
  class FakeSource {
    static instances: FakeSource[] = [];
    onopen?: () => void;
    onerror?: () => void;
    close = vi.fn();
    addEventListener = vi.fn();
    /**
     * 创建错误或测试对象，保存后续处理需要的上下文信息。
     */
    constructor() {
      FakeSource.instances.push(this);
    }
  }
  vi.stubGlobal('EventSource', FakeSource);
  const fetch = vi.fn().mockResolvedValue(ok({ id: 'user' }));
  vi.stubGlobal('fetch', fetch);
  const reconnected = vi.fn();
  const stop = subscribeMessages(vi.fn(), reconnected);
  FakeSource.instances[0]!.onopen!();
  FakeSource.instances[0]!.onerror!();
  await vi.advanceTimersByTimeAsync(1000);
  expect(fetch.mock.calls[0]![0]).toBe('/api/v1/auth/me');
  expect(FakeSource.instances).toHaveLength(2);
  FakeSource.instances[1]!.onopen!();
  expect(reconnected).toHaveBeenLastCalledWith(true);
  stop();
  await vi.advanceTimersByTimeAsync(10000);
  expect(FakeSource.instances).toHaveLength(2);
  expect(FakeSource.instances[1]!.close).toHaveBeenCalled();
});
