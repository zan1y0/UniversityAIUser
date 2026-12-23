import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { needsChunked, uploadChunked } from '../../src/api/chunked';

const MiB = 1024 * 1024;
const uploadId = '11111111-1111-4111-8111-111111111111';

/** 记录 PUT 次数与请求头，供断言“只补缺片”和“并发不超过上限”。 */
class FakeXhr {
  static puts: { url: string; size: number; token: string; sha256: string }[] = [];
  static failOnce = new Set<number>();
  upload: { onprogress?: (event: { loaded: number }) => void } = {};
  status = 0;
  responseText = '';
  withCredentials = false;
  timeout = 0;
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  onabort: (() => void) | null = null;
  private url = '';
  private headers: Record<string, string> = {};
  open(_method: string, url: string) {
    this.url = url;
  }
  setRequestHeader(name: string, value: string) {
    this.headers[name] = value;
  }
  abort() {
    this.onabort?.();
  }
  send(body: Blob) {
    const index = Number(this.url.split('/').at(-1));
    FakeXhr.puts.push({
      url: this.url,
      size: body.size,
      token: this.headers['X-CSRF-Token']!,
      sha256: this.headers['X-Chunk-SHA256']!,
    });
    if (FakeXhr.failOnce.delete(index)) {
      this.status = 422;
      this.responseText = JSON.stringify({
        code: 'CHUNK_CHECKSUM_MISMATCH',
        message: '分片校验失败，请重新上传该分片',
        traceId: 't-1',
      });
      queueMicrotask(() => this.onload?.());
      return;
    }
    this.upload.onprogress?.({ loaded: body.size });
    this.status = 200;
    this.responseText = JSON.stringify({
      code: 'OK',
      message: 'ok',
      traceId: 't-1',
      data: { uploadId, index, sizeBytes: body.size, receivedParts: [index], missingParts: [] },
    });
    queueMicrotask(() => this.onload?.());
  }
}

function json(body: unknown) {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  });
}

const session = (received: number[], totalParts: number, chunkSize: number) => ({
  id: uploadId,
  status: 'open' as const,
  fileName: 'big.bin',
  mimeType: 'application/octet-stream',
  purpose: 'qaImage' as const,
  sizeBytes: totalParts * chunkSize,
  chunkSize,
  totalParts,
  receivedParts: received,
  fileId: null,
  expiresAt: '2026-12-16T00:00:00Z',
});

describe('分片上传', () => {
  beforeEach(() => {
    FakeXhr.puts = [];
    FakeXhr.failOnce = new Set();
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('超过阈值才走分片', () => {
    expect(needsChunked(new File([new Uint8Array(1024)], 'small.bin'))).toBe(false);
    expect(needsChunked(new File([new Uint8Array(9 * MiB)], 'big.bin'))).toBe(true);
  });

  it('建会话后并发传片并合并，进度到满', async () => {
    const requests: string[] = [];
    vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
      const path = String(url);
      requests.push(`${init?.method || 'GET'} ${path}`);
      if (path.endsWith('/session/csrf'))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: { token: 'csrf-1', headerName: 'X-CSRF-Token' } });
      if (init?.method === 'POST' && path.endsWith('/files/uploads'))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: session([], 3, MiB) });
      if (path.includes('/complete'))
        return json({
          code: 'OK',
          message: 'ok',
          traceId: 't',
          data: {
            id: 'file-1',
            purpose: 'qaImage',
            mimeType: 'application/octet-stream',
            sizeBytes: 3 * MiB,
            originalName: 'big.bin',
            sha256: null,
            createdAt: '2026-12-15T00:00:00Z',
          },
        });
      throw new Error(`未预期的请求：${path}`);
    });
    const seen: number[] = [];
    const result = await uploadChunked(new File([new Uint8Array(3 * MiB)], 'big.bin'), {
      purpose: 'qaImage',
      onProgress: (progress) => seen.push(progress.loaded),
    });
    expect(result.file.id).toBe('file-1');
    expect(result.resumed).toBe(false);
    expect(FakeXhr.puts).toHaveLength(3);
    expect(FakeXhr.puts.every((put) => put.token === 'csrf-1')).toBe(true);
    expect(FakeXhr.puts.every((put) => /^[0-9a-f]{64}$/.test(put.sha256))).toBe(true);
    expect(FakeXhr.puts.map((put) => put.size)).toEqual([MiB, MiB, MiB]);
    expect(seen.at(-1)).toBe(3 * MiB);
    expect(requests.some((line) => line.includes('/complete'))).toBe(true);
  });

  it('本地有会话登记时只补缺片，进度从已传字节继续', async () => {
    const store = new Map<string, string>();
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => void store.set(key, value),
      removeItem: (key: string) => void store.delete(key),
    });
    const file = new File([new Uint8Array(3 * MiB)], 'big.bin', { lastModified: 1 });
    store.set(`uai.chunk.qaImage:big.bin:${3 * MiB}:1`, JSON.stringify({ uploadId, size: 3 * MiB }));
    vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
      const path = String(url);
      if (path.endsWith('/session/csrf'))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: { token: 'csrf-1', headerName: 'X-CSRF-Token' } });
      if (init?.method === 'GET' && path.includes(`/files/uploads/${uploadId}`))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: session([0, 1], 3, MiB) });
      if (path.includes('/complete'))
        return json({
          code: 'OK',
          message: 'ok',
          traceId: 't',
          data: {
            id: 'file-2',
            purpose: 'qaImage',
            mimeType: 'application/octet-stream',
            sizeBytes: 3 * MiB,
            originalName: 'big.bin',
            sha256: null,
            createdAt: '2026-12-15T00:00:00Z',
          },
        });
      throw new Error(`未预期的请求：${path}`);
    });
    const seen: number[] = [];
    const result = await uploadChunked(file, {
      purpose: 'qaImage',
      onProgress: (progress) => seen.push(progress.loaded),
    });
    expect(result.resumed).toBe(true);
    // 只剩第 2 片要传
    expect(FakeXhr.puts).toHaveLength(1);
    expect(FakeXhr.puts[0]!.url.endsWith('/parts/2')).toBe(true);
    // 续传时第二帧进度就是 2 片（2MiB），不是从 0 爬
    expect(seen[1]).toBe(2 * MiB);
    expect(seen.at(-1)).toBe(3 * MiB);
  });

  it('分片摘要校验失败时只重传坏片', async () => {
    vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
      const path = String(url);
      if (path.endsWith('/session/csrf'))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: { token: 'csrf-1', headerName: 'X-CSRF-Token' } });
      if (init?.method === 'POST' && path.endsWith('/files/uploads'))
        return json({ code: 'OK', message: 'ok', traceId: 't', data: session([], 3, MiB) });
      if (path.includes('/complete'))
        return json({
          code: 'OK',
          message: 'ok',
          traceId: 't',
          data: {
            id: 'file-3',
            purpose: 'qaImage',
            mimeType: 'application/octet-stream',
            sizeBytes: 3 * MiB,
            originalName: 'big.bin',
            sha256: null,
            createdAt: '2026-12-15T00:00:00Z',
          },
        });
      throw new Error(`未预期的请求：${path}`);
    });
    FakeXhr.failOnce.add(1);
    const result = await uploadChunked(new File([new Uint8Array(3 * MiB)], 'big.bin'), {
      purpose: 'qaImage',
      concurrency: 1,
      retries: 1,
    });
    expect(result.file.id).toBe('file-3');
    expect(FakeXhr.puts).toHaveLength(4);
    expect(FakeXhr.puts.filter((put) => put.url.endsWith('/parts/1'))).toHaveLength(2);
  });
});