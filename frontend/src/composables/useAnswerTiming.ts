/** 文件说明：记录当前题目在可见页面中的作答时长和改选状态。 */
import { onMounted, onBeforeUnmount, watch, type ComputedRef } from 'vue';

export function useAnswerTiming(key: ComputedRef<string>, enabled: ComputedRef<boolean>) {
  const records = new Map<string, { elapsed: number; previous?: string; changed: boolean }>();
  let ticking = '';
  let started = 0;
  function record(id: string) {
    if (!records.has(id)) records.set(id, { elapsed: 0, changed: false });
    return records.get(id)!;
  }
  function update() {
    const now = performance.now();
    if (ticking) record(ticking).elapsed += now - started;
    ticking = enabled.value && document.visibilityState === 'visible' ? key.value : '';
    started = now;
  }
  watch([key, enabled], update, { immediate: true, flush: 'sync' });
  onMounted(() => document.addEventListener('visibilitychange', update));
  onBeforeUnmount(() => {
    update();
    ticking = '';
    document.removeEventListener('visibilitychange', update);
  });
  return {
    seed(id: string, elapsed: number) {
      record(id).elapsed = elapsed;
    },
    choose(answer: string[]) {
      if (!key.value || !answer.length) return;
      const current = record(key.value);
      const serialized = JSON.stringify([...answer].sort());
      current.changed ||= current.previous !== undefined && current.previous !== serialized;
      current.previous = serialized;
    },
    snapshot(id = key.value) {
      update();
      const current = record(id);
      return {
        durationMs: Math.min(86_400_000, Math.round(current.elapsed)),
        changed: current.changed,
      };
    },
  };
}
