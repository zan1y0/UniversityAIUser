/** 按资源合并编辑；网络写入串行，flush 等待全部保存成功，失败项保留用于重试。 */
export function createDebouncedSaveQueue<K, V>(
  save: (key: K, value: V) => Promise<void>,
  wait = 500,
  onError: (error: unknown) => void = () => undefined,
) {
  const pending = new Map<K, { value: V; version: number }>();
  const versions = new Map<K, number>();
  let timer: ReturnType<typeof setTimeout> | undefined;
  let tail: Promise<void> = Promise.resolve();
  let closed = false;
  function drain(): Promise<void> {
    const batch = [...pending];
    pending.clear();
    const next = tail.then(async () => {
      for (let index = 0; index < batch.length && !closed; index++) {
        const [key, value] = batch[index]!;
        try {
          await save(key, value.value);
        } catch (error) {
          for (const [retryKey, retryValue] of batch.slice(index)) {
            if (versions.get(retryKey) === retryValue.version && !pending.has(retryKey))
              pending.set(retryKey, retryValue);
          }
          throw error;
        }
      }
    });
    tail = next.catch(() => undefined);
    return next;
  }
  return {
    schedule(key: K, value: V) {
      if (closed) return;
      const version = (versions.get(key) ?? 0) + 1;
      versions.set(key, version);
      pending.set(key, { value, version });
      clearTimeout(timer);
      timer = setTimeout(() => {
        timer = undefined;
        void drain().catch(onError);
      }, wait);
    },
    async flush() {
      clearTimeout(timer);
      timer = undefined;
      await tail;
      while (!closed && pending.size) await drain();
    },
    cancel() {
      closed = true;
      clearTimeout(timer);
      pending.clear();
      versions.clear();
    },
  };
}
