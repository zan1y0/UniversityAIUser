import { beforeEach, describe, expect, it } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { ApiError } from '../../src/api/errors';
import { registerDiscard } from '../../src/api/upload';
import { useTransfersStore } from '../../src/stores/transfers';

const flush = () => new Promise((resolve) => setTimeout(resolve, 0));

describe('传输任务暂停与取消', () => {
  beforeEach(() => setActivePinia(createPinia()));

  it('暂停保留任务与断点清理器，继续后可以完成', async () => {
    const store = useTransfersStore();
    let attempts = 0;
    let discarded = 0;
    const promise = store.upload('big.bin', async ({ signal }) => {
      attempts += 1;
      registerDiscard(signal, () => {
        discarded += 1;
      });
      if (attempts === 1)
        await new Promise((_, reject) =>
          signal.addEventListener('abort', () => reject(new ApiError('操作已停止', 'CANCELLED')), {
            once: true,
          }),
        );
      return 'file-1';
    });
    await flush();
    const id = store.items[0]!.id;
    store.pause(id);
    await flush();
    expect(store.items[0]!.status).toBe('paused');
    expect(discarded).toBe(0);
    store.resume(id);
    await expect(promise).resolves.toBe('file-1');
    expect(attempts).toBe(2);
    expect(store.items[0]!.status).toBe('done');
  });

  it('暂停后再取消会执行彻底删除回调并结束任务', async () => {
    const store = useTransfersStore();
    let discarded = 0;
    const promise = store.upload('big.bin', async ({ signal }) => {
      registerDiscard(signal, () => {
        discarded += 1;
      });
      await new Promise((_, reject) =>
        signal.addEventListener('abort', () => reject(new ApiError('操作已停止', 'CANCELLED')), {
          once: true,
        }),
      );
      return 'never';
    });
    await flush();
    const id = store.items[0]!.id;
    store.pause(id);
    await flush();
    store.cancel(id);
    await expect(promise).rejects.toMatchObject({ code: 'CANCELLED' });
    expect(discarded).toBe(1);
    expect(store.items[0]!.status).toBe('cancelled');
  });
});