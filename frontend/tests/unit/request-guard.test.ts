import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { clearCsrf, request } from '../../src/api/client';
const ok = (data: unknown) =>
  new Response(JSON.stringify({ code: 'OK', message: 'ok', traceId: 'test', data }));
beforeEach(clearCsrf);
afterEach(() => {
  clearCsrf();
  vi.unstubAllGlobals();
});
it('同一动作的重复点击共用进行中的请求，完成后允许再次操作', async () => {
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const fetcher = vi.fn((url: string) =>
    url.endsWith('/session/csrf')
      ? Promise.resolve(ok({ token: 'csrf-token', headerName: 'X-CSRF-Token' }))
      : gate.then(() => ok({ accepted: true })),
  );
  vi.stubGlobal('fetch', fetcher);
  const first = request('/submit', {
    method: 'POST',
    body: { answer: 'A', requestId: 'first' },
    idempotencyKey: 'first',
  });
  const repeated = request('/submit', {
    method: 'POST',
    body: { answer: 'A', requestId: 'second' },
    idempotencyKey: 'second',
  });
  expect(first).toBe(repeated);
  await vi.waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
  release();
  await first;
  await repeated;
  await request('/submit', {
    method: 'POST',
    body: { answer: 'A', requestId: 'third' },
    idempotencyKey: 'third',
  });
  expect(fetcher).toHaveBeenCalledTimes(3);
});
it('不同答案不能被合并', async () => {
  const fetcher = vi.fn((url: string) =>
    Promise.resolve(
      ok(
        url.endsWith('/session/csrf')
          ? { token: 'csrf-token', headerName: 'X-CSRF-Token' }
          : { saved: true },
      ),
    ),
  );
  vi.stubGlobal('fetch', fetcher);
  await Promise.all([
    request('/answer', { method: 'PUT', body: { answer: 'A' } }),
    request('/answer', { method: 'PUT', body: { answer: 'B' } }),
  ]);
  expect(fetcher).toHaveBeenCalledTimes(3);
});
