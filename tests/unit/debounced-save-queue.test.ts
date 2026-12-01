import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createDebouncedSaveQueue } from '../../src/composables/debouncedSaveQueue';
beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());
describe('答案保存队列', () => {
  it('同题连续修改仅保存最后一次，交卷前 flush 立即保存', async () => {
    const save = vi.fn(async () => undefined);
    const queue = createDebouncedSaveQueue<string, string>(save);
    queue.schedule('q1', 'A');
    queue.schedule('q1', 'B');
    await vi.advanceTimersByTimeAsync(499);
    expect(save).not.toHaveBeenCalled();
    await queue.flush();
    expect(save).toHaveBeenCalledExactlyOnceWith('q1', 'B');
  });
  it('写请求串行，flush 等待正在保存的请求', async () => {
    let release!: () => void;
    const save = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<void>((r) => {
            release = r;
          }),
      )
      .mockResolvedValue(undefined);
    const queue = createDebouncedSaveQueue<string, string>(save);
    queue.schedule('q1', 'A');
    await vi.advanceTimersByTimeAsync(500);
    queue.schedule('q2', 'B');
    let done = false;
    const flushed = queue.flush().then(() => {
      done = true;
    });
    await vi.advanceTimersByTimeAsync(0);
    expect(done).toBe(false);
    expect(save).toHaveBeenCalledTimes(1);
    release();
    await flushed;
    expect(save).toHaveBeenCalledTimes(2);
    expect(done).toBe(true);
  });
  it('保存失败阻止交卷且保留最后答案用于重试', async () => {
    const save = vi.fn().mockRejectedValueOnce(new Error('offline')).mockResolvedValue(undefined);
    const queue = createDebouncedSaveQueue<string, string>(save);
    queue.schedule('q1', 'B');
    await expect(queue.flush()).rejects.toThrow('offline');
    await queue.flush();
    expect(save).toHaveBeenCalledTimes(2);
    expect(save).toHaveBeenLastCalledWith('q1', 'B');
  });
  it('卸载后取消延迟任务', async () => {
    const save = vi.fn(async () => undefined);
    const queue = createDebouncedSaveQueue(save);
    queue.schedule('q1', 'A');
    queue.cancel();
    await vi.advanceTimersByTimeAsync(1000);
    expect(save).not.toHaveBeenCalled();
  });
  it('旧请求失败时不能把旧答案重新排到新答案后面', async () => {
    let rejectOld!: (error: Error) => void;
    const save = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<void>((_, reject) => {
            rejectOld = reject;
          }),
      )
      .mockResolvedValue(undefined);
    const onError = vi.fn();
    const queue = createDebouncedSaveQueue<string, string>(save, 500, onError);
    queue.schedule('q1', 'old');
    await vi.advanceTimersByTimeAsync(500);
    queue.schedule('q1', 'latest');
    await vi.advanceTimersByTimeAsync(500);
    rejectOld(new Error('network'));
    await vi.advanceTimersByTimeAsync(0);
    await queue.flush();
    expect(save).toHaveBeenCalledTimes(2);
    expect(save).toHaveBeenLastCalledWith('q1', 'latest');
  });
});
