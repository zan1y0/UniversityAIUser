import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemorySink, downloadResumable } from '../../src/api/resumable';

const uuid = '11111111-1111-4111-8111-111111111111';
const payload = new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8]);

function rangeStart(header: string | null): number {
  const match = header ? /bytes=(\d+)-/.exec(header) : null;
  return match ? Number(match[1]) : 0;
}
/** 只回 8 字节文件里的一段，行为和真实 Range 服务端一致。 */
function sliceResponse(start: number) {
  const body = payload.subarray(start);
  return new Response(body as unknown as BodyInit, {
    status: start > 0 ? 206 : 200,
    headers: {
      'Content-Type': 'application/pdf',
      'Content-Length': String(body.byteLength),
      ...(start > 0 ? { 'Content-Range': `bytes ${start}-7/8` } : {}),
      ETag: '"file-1-8"',
    },
  });
}

describe('可续传下载', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('连接提前结束后用 Range 从断点续，最终字节完整', async () => {
    const calls: { range: string | null; ifRange: string | null }[] = [];
    vi.stubGlobal('fetch', async (_url: string, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      calls.push({ range: headers.get('Range'), ifRange: headers.get('If-Range') });
      const start = rangeStart(headers.get('Range'));
      if (calls.length === 1)
        // 只给 3 个字节就结束，声明总长 8：模拟连接被中途掐断
        return new Response(new Uint8Array([1, 2, 3]) as unknown as BodyInit, {
          status: 206,
          headers: {
            'Content-Type': 'application/pdf',
            'Content-Length': '8',
            'Content-Range': 'bytes 0-7/8',
            ETag: '"file-1-8"',
          },
        });
      return sliceResponse(start);
    });
    const seen: number[] = [];
    const result = await downloadResumable(
      'op007',
      { path: { id: uuid } },
      { onProgress: (progress) => seen.push(progress.loaded) },
    );
    expect(calls).toHaveLength(2);
    expect(calls[0]!.range).toBeNull();
    // 第二次请求必须带断点位置与 If-Range，服务端才不会给出新旧混合的字节
    expect(calls[1]!.range).toBe('bytes=3-');
    expect(calls[1]!.ifRange).toBe('"file-1-8"');
    expect(result.resumed).toBe(true);
    expect(result.sizeBytes).toBe(8);
    expect(new Uint8Array(await result.blob!.arrayBuffer())).toEqual(payload);
    expect(seen.at(-1)).toBe(8);
  });

  it('服务端忽略 Range 返回整文件时从头重写，不拼接', async () => {
    let call = 0;
    vi.stubGlobal('fetch', async () => {
      call += 1;
      if (call === 1)
        return new Response(new Uint8Array([9, 9, 9]) as unknown as BodyInit, {
          status: 206,
          headers: { 'Content-Length': '4', 'Content-Range': 'bytes 0-3/4' },
        });
      // 代理不认 Range：回 200 全量
      return new Response(new Uint8Array([1, 2, 3, 4]) as unknown as BodyInit, {
        status: 200,
        headers: { 'Content-Length': '4' },
      });
    });
    const result = await downloadResumable('op007', { path: { id: uuid } }, {});
    expect(result.sizeBytes).toBe(4);
    expect(new Uint8Array(await result.blob!.arrayBuffer())).toEqual(new Uint8Array([1, 2, 3, 4]));
  });

  it('416 时重置后从头下载', async () => {
    let call = 0;
    vi.stubGlobal('fetch', async () => {
      call += 1;
      if (call === 1)
        return new Response(new Uint8Array([1, 2]) as unknown as BodyInit, {
          status: 206,
          headers: { 'Content-Length': '99', 'Content-Range': 'bytes 0-98/99' },
        });
      if (call === 2) return new Response('{}', { status: 416 });
      return new Response(new Uint8Array([7, 7]) as unknown as BodyInit, {
        status: 200,
        headers: { 'Content-Length': '2' },
      });
    });
    const sink = new MemorySink();
    const result = await downloadResumable('op007', { path: { id: uuid } }, { sink, retries: 2 });
    expect(result.sizeBytes).toBe(2);
    expect(new Uint8Array(await result.blob!.arrayBuffer())).toEqual(new Uint8Array([7, 7]));
  });

  it('错误响应按契约码抛出，不吞成网络错误', async () => {
    vi.stubGlobal(
      'fetch',
      async () =>
        new Response(JSON.stringify({ code: 'NOT_FOUND', message: '文件不存在', traceId: 't-1' }), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
    );
    await expect(downloadResumable('op007', { path: { id: uuid } }, {})).rejects.toMatchObject({
      code: 'NOT_FOUND',
      status: 404,
      message: '文件不存在',
    });
  });

  it('取消时抛 CANCELLED 且不再重试', async () => {
    const controller = new AbortController();
    vi.stubGlobal('fetch', async (_url: string, init?: RequestInit) => {
      return new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () =>
          reject(new DOMException('aborted', 'AbortError')),
        );
        controller.abort();
      });
    });
    await expect(
      downloadResumable('op007', { path: { id: uuid } }, { signal: controller.signal }),
    ).rejects.toMatchObject({ code: 'CANCELLED' });
  });
});