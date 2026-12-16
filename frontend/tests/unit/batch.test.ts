import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { uploadBatch } from '../../src/api/batch';

/** 记录每次上传的时间戳，用来验证并发上限；同时按需制造失败。 */
class FakeXhr {
  static running = 0;
  static peak = 0;
  static order: string[] = [];
  static fail = new Set<string>();
  upload: { onprogress?: (event: { loaded: number }) => void } = {};
  status = 0;
  responseText = '';
  withCredentials = false;
  timeout = 0;
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  onabort: (() => void) | null = null;
  open() {}
  setRequestHeader() {}
  abort() {
    this.onabort?.();
  }
  send(body: FormData) {
    const file = body.get('file') as File;
    FakeXhr.running += 1;
    FakeXhr.peak = Math.max(FakeXhr.peak, FakeXhr.running);
    FakeXhr.order.push(file.name);
    setTimeout(() => {
      FakeXhr.running -= 1;
      if (FakeXhr.fail.has(file.name)) {
        this.status = 500;
        this.responseText = JSON.stringify({
          code: 'INTERNAL_ERROR',
          message: '服务端出错',
          traceId: 't',
        });
      } else {
        this.upload.onprogress?.({ loaded: file.size });
        this.status = 201;
        this.responseText = JSON.stringify({
          code: 'OK',
          message: 'ok',
          traceId: 't',
          data: {
            id: '11111111-1111-4111-8111-111111111111',
            purpose: 'attachment',
            mimeType: 'application/octet-stream',
            sizeBytes: file.size,
            durationSeconds: null,
            originalName: file.name,
            createdAt: '2026-12-15T00:00:00Z',
          },
        });
      }
      this.onload?.();
    }, 1);
  }
}

function file(name: string, size: number) {
  return new File([new Uint8Array(size)], name, { type: 'application/octet-stream' });
}

describe('批量上传', () => {
  beforeEach(() => {
    FakeXhr.running = 0;
    FakeXhr.peak = 0;
    FakeXhr.order = [];
    FakeXhr.fail = new Set();
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    vi.stubGlobal('fetch', async (url: string) => {
      const path = String(url);
      if (path.endsWith('/session/csrf'))
        return new Response(
          JSON.stringify({
            code: 'OK',
            message: 'ok',
            traceId: 't',
            data: { token: 'csrf-1', headerName: 'X-CSRF-Token' },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        );
      throw new Error(`未预期的请求：${path}`);
    });
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('并发不超过上限且结果顺序与入参一致', async () => {
    const files = [file('a.bin', 1024), file('b.bin', 2048), file('c.bin', 4096), file('d.bin', 512)];
    const result = await uploadBatch(files, { purpose: 'attachment', concurrency: 2 });
    expect(FakeXhr.peak).toBeLessThanOrEqual(2);
    expect(result.map((item) => item.file.name)).toEqual(['a.bin', 'b.bin', 'c.bin', 'd.bin']);
    expect(result.every((item) => item.ref?.id === '11111111-1111-4111-8111-111111111111')).toBe(true);
    expect(result.every((item) => !item.error)).toBe(true);
  });

  it('汇总进度按总字节推进并收尾为满值', async () => {
    const files = [file('a.bin', 1000), file('b.bin', 3000)];
    const seen: number[] = [];
    await uploadBatch(files, {
      purpose: 'attachment',
      concurrency: 1,
      onProgress: (progress) => {
        expect(progress.total).toBe(4000);
        expect(progress.ratio).toBeLessThanOrEqual(1);
        seen.push(progress.loaded);
      },
    });
    expect(seen.at(-1)).toBe(4000);
    expect([...seen].sort((a, b) => a - b)).toEqual(seen);
  });

  it('单个文件失败不影响其他文件，且都失败时抛错', async () => {
    FakeXhr.fail = new Set(['b.bin']);
    const partial = await uploadBatch([file('a.bin', 16), file('b.bin', 32)], {
      purpose: 'attachment',
      concurrency: 1,
    });
    expect(partial[0].ref?.id).toBe('11111111-1111-4111-8111-111111111111');
    expect(partial[1].ref).toBeUndefined();
    expect(partial[1].error?.message).toContain('服务端出错');

    FakeXhr.fail = new Set(['c.bin']);
    await expect(
      uploadBatch([file('c.bin', 8)], { purpose: 'attachment', concurrency: 1 }),
    ).rejects.toThrow('服务端出错');
  });
});