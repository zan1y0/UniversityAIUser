<script setup lang="ts">
import { onBeforeUnmount, onMounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';

const route = useRoute();

const TICK_MS = 15000;
const SLICE_MS = 5 * 60 * 1000;
const IDLE_MS = 3 * 60 * 1000;
const MIN_MS = 30 * 1000;
const COLLECT_PATHS = [
  '/public-courses',
  '/professional-courses',
  '/qa',
  '/practice',
  '/planning',
  '/exams',
  '/interview',
];

let startAt: number | null = null;
let activePath = '';
let lastActive = 0;
let ticker = 0;
let throttled = 0;
let disposed = false;

function collectable(path: string): boolean {
  return COLLECT_PATHS.some((p) => path === p || path.startsWith(`${p}/`));
}

function studyType(path: string): 'reading' | 'practice' | 'qa' | 'mockExam' | 'interview' {
  if (path.startsWith('/practice')) return 'practice';
  if (path.startsWith('/qa')) return 'qa';
  if (path.startsWith('/exams')) return 'mockExam';
  if (path.startsWith('/interview')) return 'interview';
  return 'reading';
}

function active(now = Date.now()): boolean {
  return document.visibilityState === 'visible' && now - lastActive < IDLE_MS;
}

async function flush(until = Date.now()): Promise<void> {
  const from = startAt;
  const path = activePath;
  startAt = null;
  activePath = '';
  if (from === null) return;
  const to = Math.min(until, Date.now());
  if (to - from < MIN_MS) return;
  const eventId = crypto.randomUUID();
  try {
    await execute(
      'op071',
      {
        body: {
          eventId,
          type: studyType(path),
          startAt: new Date(from).toISOString(),
          endAt: new Date(to).toISOString(),
          taskId: null,
          focusSelfReport: null,
        },
      },
      { key: eventId },
    );
    if (!disposed) window.dispatchEvent(new Event('study-recorded'));
  } catch {
    /* 计时上报失败不打断学习，也不在本地伪造时长。 */
  }
}

function markActive(): void {
  lastActive = Date.now();
  if (!collectable(route.path)) {
    void flush(lastActive);
    return;
  }
  if (startAt === null && active()) {
    startAt = Date.now();
    activePath = route.path;
  }
}

function tick(): void {
  if (disposed) return;
  const now = Date.now();
  if (!active(now)) {
    void flush(lastActive);
    return;
  }
  if (startAt !== null && now - startAt >= SLICE_MS) void flush(now);
}

function onVisibility(): void {
  if (document.visibilityState === 'visible') markActive();
  else void flush(lastActive);
}

function onUnload(): void {
  void flush(lastActive);
}

function onInteract(): void {
  const now = Date.now();
  if (now - throttled < 1000) return;
  throttled = now;
  markActive();
}

watch(
  () => route.path,
  () => {
    void flush(lastActive);
    markActive();
  },
);

onMounted(() => {
  markActive();
  ticker = window.setInterval(tick, TICK_MS);
  window.addEventListener('pointerdown', onInteract, { passive: true });
  window.addEventListener('keydown', onInteract);
  window.addEventListener('scroll', onInteract, { passive: true });
  document.addEventListener('visibilitychange', onVisibility);
  window.addEventListener('pagehide', onUnload);
});

onBeforeUnmount(() => {
  disposed = true;
  window.clearInterval(ticker);
  window.removeEventListener('pointerdown', onInteract);
  window.removeEventListener('keydown', onInteract);
  window.removeEventListener('scroll', onInteract);
  document.removeEventListener('visibilitychange', onVisibility);
  window.removeEventListener('pagehide', onUnload);
  void flush(lastActive);
});
</script>

<template>
  <span class="study-tracker" aria-hidden="true"></span>
</template>

<style scoped>
.study-tracker {
  display: none;
}
</style>
