import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { ApiError } from '../../src/api/errors';
import { prepare } from '../../src/api/contract';
import { downloadWithProgress } from '../../src/api/transfer';
import { useTransfersStore } from '../../src/stores/transfers';

const uuid = '11111111-1111-4111-8111-111111111111';

describe('传输通道的契约校验', () => {
  it('拒绝契约未声明的查询参数', () => {
    expect(() => prepare('op007', { path: { id: uuid }, query: { foo: '1' } })).toThrow(
      '操作包含未约定的参数',
    );
  });
  it('缺少必填路径参数时提示补齐', () => {
    expect(() => prepare('op007', {})).toThrow('请选择或填写所需的关联资料');
  });
  it('按契约拼出带查询串的路径', () => {
    const { path } = prepare('op009', { path: { id: uuid } });
    expect(path).toBe(`/jobs/${uuid}`);
  });
});

describe('传输任务登记', () => {
  beforeEach(() => setActivePinia(createPinia()));

  it('进度写入登记项，成功后标为完成并延时移除', async () => {
    vi.useFakeTimers();
    try {
      const store = useTransfersStore();
      const task = store.upload('题目图片.png', async ({ report }) => {
        report({ loaded: 5, total: 10, ratio: 0.5 });
        expect(store.items[0]?.ratio).toBe(0.5);
        return 'done-result';
      });
      await expect(task).resolves.toBe('done-result');
      expect(store.items[0]?.status).toBe('done');
      expect(store.items[0]?.ratio).toBe(1);
      vi.advanceTimersByTime(1300);
      expect(store.items).toHaveLength(0);
    } finally {
      vi.useRealTimers();
    }
  });

  it('失败项保留原因，直到用户关闭', async () => {
    const store = useTransfersStore();
    await expect(
      store.download('真题.pdf', async () => {
        throw new ApiError('网络中断，请重试', 'NETWORK');
      }),
    ).rejects.toThrow('网络中断，请重试');
    expect(store.items[0]?.status).toBe('failed');
    expect(store.items[0]?.message).toBe('网络中断，请重试');
    expect(store.visible).toBe(true);
    store.dismiss(store.items[0]!.id);
    expect(store.items).toHaveLength(0);
    expect(store.visible).toBe(false);
  });

  it('取消会中断底层信号并标记为已取消', async () => {
    vi.useFakeTimers();
    try {
      const store = useTransfersStore();
      const task = store.upload(
        '大文件.bin',
        ({ signal }) =>
          new Promise<string>((_resolve, reject) => {
            signal.addEventListener(
              'abort',
              () => reject(new ApiError('操作已停止', 'CANCELLED')),
              { once: true },
            );
          }),
      );
      await Promise.resolve();
      expect(store.running).toHaveLength(1);
      store.cancel(store.items[0]!.id);
      await expect(task).rejects.toThrow('操作已停止');
      expect(store.items[0]?.status).toBe('cancelled');
      vi.advanceTimersByTime(900);
      expect(store.items).toHaveLength(0);
    } finally {
      vi.useRealTimers();
    }
  });

  it('清空会同时中断进行中的传输', async () => {
    const store = useTransfersStore();
    const task = store.upload(
      '大文件.bin',
      ({ signal }) =>
        new Promise<string>((_resolve, reject) => {
          signal.addEventListener('abort', () => reject(new ApiError('操作已停止', 'CANCELLED')), {
            once: true,
          });
        }),
    );
    await Promise.resolve();
    store.reset();
    await expect(task).rejects.toThrow('操作已停止');
    expect(store.items).toHaveLength(0);
  });
});

describe('带进度的下载', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('分段读取时回报进度，并取 RFC 5987 的真实文件名', async () => {
    const chunks = [new Uint8Array([1, 2, 3]), new Uint8Array([4, 5])];
    vi.stubGlobal('fetch', async () => {
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          for (const chunk of chunks) controller.enqueue(chunk);
          controller.close();
        },
      });
      return new Response(body, {
        headers: {
          'Content-Type': 'application/pdf',
          'Content-Length': '5',
          'Content-Disposition': `attachment; filename="zhenti.pdf"; filename*=UTF-8''${encodeURIComponent('真题.pdf')}`,
        },
      });
    });
    const seen: number[] = [];
    const result = await downloadWithProgress(
      'op007',
      { path: { id: uuid } },
      { onProgress: (progress) => seen.push(progress.loaded) },
    );
    expect(result.filename).toBe('真题.pdf');
    expect(result.blob.size).toBe(5);
    expect(seen[0]).toBe(0);
    expect(seen.at(-1)).toBe(5);
    expect(seen.every((loaded, index) => index === 0 || loaded >= seen[index - 1]!)).toBe(true);
  });

  it('错误响应按契约码抛出 ApiError', async () => {
    vi.stubGlobal(
      'fetch',
      async () =>
        new Response(JSON.stringify({ code: 'NOT_FOUND', message: '文件不存在', traceId: 't-1' }), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
    );
    await expect(downloadWithProgress('op007', { path: { id: uuid } }, {})).rejects.toMatchObject({
      code: 'NOT_FOUND',
      status: 404,
      message: '文件不存在',
    });
  });
});
