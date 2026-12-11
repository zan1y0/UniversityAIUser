import { onBeforeUnmount, onMounted, ref } from 'vue';
import { getCsrfToken } from '../api/client';

export type BehaviorEvent = {
  eventId: string;
  name: string;
  occurredAt: string;
  page: string;
  module: string;
  itemId?: string;
  itemType?: string;
  source?: string;
  recommendationId?: string;
  attemptId?: string;
  subjectId?: string;
  knowledgeId?: string;
  kind?: string;
  difficulty?: string;
  props: Record<string, unknown>;
};

const SESSION_KEY = 'kaoyan.behavior.session';
const SENSITIVE = /pass(word)?|token|secret|captcha|credential|authorization|cookie/i;
const MAX_QUEUE = 10;
const queue: BehaviorEvent[] = [];
let timer: number | undefined;
let flushing = false;

function sessionId(): string {
  let id = sessionStorage.getItem(SESSION_KEY);
  if (!id) {
    id = crypto.randomUUID();
    sessionStorage.setItem(SESSION_KEY, id);
  }
  return id;
}

function moduleOf(page: string): string {
  if (page.startsWith('/practice')) return 'M06';
  if (page.startsWith('/wrong-book')) return 'M06';
  if (page.startsWith('/public-courses')) return 'M03';
  if (page.startsWith('/professional-courses')) return 'M04';
  if (page.startsWith('/qa')) return 'M05';
  return 'WEB';
}

/** 页面滚动进度（0-100）；没有可滚动空间时固定为 0。 */
function scrollPercent(): number {
  const doc = document.documentElement;
  const max = doc.scrollHeight - doc.clientHeight;
  if (max <= 0) return 0;
  return Math.round(Math.max(0, Math.min(100, (doc.scrollTop / max) * 100)));
}

/** 只保留短标量，敏感字段直接丢弃，避免密码、令牌或验证码进入埋点。 */
function clean(props: Record<string, unknown> | undefined): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  if (!props) return out;
  for (const [key, value] of Object.entries(props)) {
    if (SENSITIVE.test(key)) continue;
    if (typeof value === 'number' && Number.isFinite(value)) out[key] = value;
    else if (typeof value === 'boolean') out[key] = value;
    else if (typeof value === 'string' && value.length <= 160) out[key] = value;
  }
  return out;
}

export function track(
  name: string,
  props?: Record<string, unknown>,
  meta: Partial<Omit<BehaviorEvent, 'eventId' | 'name' | 'occurredAt' | 'page' | 'module' | 'props'>> = {},
): void {
  const page = location.pathname;
  queue.push({
    eventId: crypto.randomUUID(),
    name,
    occurredAt: new Date().toISOString(),
    page,
    module: moduleOf(page),
    source: meta.source ?? 'web',
    ...meta,
    props: clean(props),
  });
  if (queue.length >= MAX_QUEUE) void flush();
  else if (!timer) timer = window.setTimeout(() => void flush(), 5000);
}

export async function flush(keepalive = false): Promise<void> {
  if (flushing || !queue.length) return;
  flushing = true;
  if (timer) {
    clearTimeout(timer);
    timer = undefined;
  }
  const events = queue.splice(0, 50);
  try {
    const token = await getCsrfToken();
    const response = await fetch(`${import.meta.env.VITE_API_BASE || '/api/v1'}/analytics/behavior-events`, {
      method: 'POST',
      credentials: 'include',
      keepalive,
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': token },
      body: JSON.stringify({
        sessionId: sessionId(),
        appVersion: 'web-learning-1.0',
        sentAt: new Date().toISOString(),
        events,
      }),
    });
    if (!response.ok) throw new Error(`behavior ${response.status}`);
  } catch {
    // 网络或登录失效时保留最近一批，下次定时重试；不让埋点阻断业务。
    queue.unshift(...events.slice(-30));
  } finally {
    flushing = false;
    if (queue.length && !timer) timer = window.setTimeout(() => void flush(), 5000);
  }
}

const observed = new WeakMap<Element, boolean>();
let observer: IntersectionObserver | undefined;

/** 卡片真正进入可视区域后记录一次曝光，同一元素只记一次。 */
export function trackExposure(
  element: Element,
  meta: Partial<Omit<BehaviorEvent, 'eventId' | 'name' | 'occurredAt' | 'page' | 'module' | 'props'>> & {
    props?: Record<string, unknown>;
  },
): void {
  if (observed.get(element)) return;
  observer ??= new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (!entry.isIntersecting || entry.intersectionRatio < 0.5) continue;
        const target = entry.target as Element & { __behaviorMeta?: typeof meta };
        if (observed.get(target)) continue;
        observed.set(target, true);
        const m = target.__behaviorMeta || {};
        track('card_exposure', { position: Math.round(entry.boundingClientRect.top) }, m);
        observer?.unobserve(target);
      }
    },
    { threshold: [0.5] },
  );
  (element as Element & { __behaviorMeta?: typeof meta }).__behaviorMeta = meta;
  observer.observe(element);
}

/** 页面有效停留：仅在可见、聚焦且 30 秒内有操作时累计，切后台立即暂停。 */
export function usePageDwell(source: string, item?: { itemId?: string; itemType?: string }) {
  const activeMs = ref(0);
  const visibleMs = ref(0);
  const idleMs = ref(0);
  const pausedCount = ref(0);
  let last = performance.now();
  let lastActivity = Date.now();
  let visible = document.visibilityState === 'visible';
  let focused = document.hasFocus();
  const activity = () => (lastActivity = Date.now());
  const onVisibility = () => {
    visible = document.visibilityState === 'visible';
    if (!visible) pausedCount.value += 1;
  };
  const onFocus = () => (focused = true);
  const onBlur = () => {
    focused = false;
    pausedCount.value += 1;
  };
  const tick = window.setInterval(() => {
    const now = performance.now();
    const delta = Math.min(2000, now - last);
    last = now;
    if (!visible) return;
    visibleMs.value += delta;
    if (!focused || Date.now() - lastActivity > 30000) {
      idleMs.value += delta;
      return;
    }
    activeMs.value += delta;
  }, 1000);
  const flushDwell = () => {
    if (visibleMs.value < 1000) return;
    // 事件名必须与后端字典的 page_leave 一致，dwellMs 只上报有效学习时长（activeMs）。
    track(
      'page_leave',
      {
        dwellMs: Math.round(activeMs.value),
        scrollPct: scrollPercent(),
      },
      { source, itemId: item?.itemId, itemType: item?.itemType },
    );
  };
  onMounted(() => {
    last = performance.now();
    ['pointermove', 'keydown', 'scroll', 'touchstart'].forEach((name) =>
      window.addEventListener(name, activity, { passive: true }),
    );
    document.addEventListener('visibilitychange', onVisibility);
    window.addEventListener('focus', onFocus);
    window.addEventListener('blur', onBlur);
    window.addEventListener('pagehide', () => {
      flushDwell();
      void flush(true);
    });
  });
  onBeforeUnmount(() => {
    clearInterval(tick);
    ['pointermove', 'keydown', 'scroll', 'touchstart'].forEach((name) =>
      window.removeEventListener(name, activity),
    );
    document.removeEventListener('visibilitychange', onVisibility);
    window.removeEventListener('focus', onFocus);
    window.removeEventListener('blur', onBlur);
    flushDwell();
  });
  return { activeMs, visibleMs, idleMs, pausedCount };
}

/** 点赞/收藏记录新增与取消；分享只在通道确实被打开后记录。 */
export function trackToggle(kind: 'like' | 'favorite', active: boolean, meta: Record<string, string>) {
  track(`${kind}_toggle`, { action: active ? 'add' : 'remove', targetType: meta.itemType }, meta);
}

export function trackShare(channel: string, meta: Record<string, string>) {
  track('share', { channel, targetType: meta.itemType }, meta);
}
