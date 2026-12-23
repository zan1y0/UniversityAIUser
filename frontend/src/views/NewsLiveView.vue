<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { execute, subscribeEvents } from '../api/contract';
import { ApiError } from '../api/client';
import type { Milestone, Notice } from '../api/generated';
import AppIcon from '../components/AppIcon.vue';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const track = ref<HTMLElement | null>(null);
const dragging = ref(false);
let startX = 0;
let startLeft = 0;

const categoryText: Record<string, string> = {
  policy: '政策',
  schoolNotice: '院校通知',
  registration: '报名',
  confirmation: '确认',
  admissionTicket: '准考证',
  exam: '考试',
};
const milestoneText: Record<string, string> = {
  registration: '网上报名',
  confirmation: '材料核验',
  admissionTicket: '打印准考证',
  exam: '初试',
};
const chinaDate = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});
const currentDate = chinaDate.formatToParts(new Date());
const currentYear =
  Number(currentDate.find((p) => p.type === 'year')?.value) +
  (Number(currentDate.find((p) => p.type === 'month')?.value) >= 9 ? 1 : 0);
const year = ref(currentYear);
const years = [currentYear - 1, currentYear, currentYear + 1];
const milestones = ref<Milestone[]>([]);
const notices = ref<Notice[]>([]);
const busy = ref(false);
const errorText = ref('');
const lastLoaded = ref('');
const total = ref(0);
let closeEvents: (() => void) | undefined;
let timer: number | undefined;
let pending = false;
let disposed = false;

const now = ref(Date.now());

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}
function fmt(iso: string | null) {
  if (!iso) return '待公布';
  return chinaDate.format(new Date(iso)).replaceAll('/', '.');
}
function fmtRange(startIso: string | null, endIso: string | null) {
  if (!startIso) return '待公布';
  if (!endIso) return fmt(startIso);
  const start = fmt(startIso);
  const end = fmt(endIso);
  if (start === end) return start;
  const sameMonth = start.slice(0, 7) === end.slice(0, 7);
  return `${start} – ${sameMonth ? end.slice(-2) : end}`;
}

const nodes = computed(() =>
  Object.entries(milestoneText).map(([type, name]) => {
    const m = milestones.value.find((mark) => mark.type === type && mark.verified);
    const start = m?.startsAt ? new Date(m.startsAt).getTime() : 0;
    const end = m?.endsAt ? new Date(m.endsAt).getTime() : start;
    const state = !start
      ? 'pending'
      : end < now.value
        ? 'done'
        : start <= now.value
          ? 'now'
          : 'soon';
    return {
      id: m?.id ?? type,
      name,
      range: fmtRange(m?.startsAt ?? null, m?.endsAt ?? null),
      state,
      stateText:
        state === 'pending'
          ? '待核验'
          : state === 'done'
            ? '已结束'
            : state === 'now'
              ? '进行中'
              : `${Math.ceil((start - now.value) / 86400000)} 天后开始`,
      source: m?.sources.find((s) => safeSource(s.url)),
    };
  }),
);

const innerWidth = computed(() => Math.max(0, nodes.value.length - 1) * 296 + 280);

async function load() {
  if (disposed) return;
  now.value = Date.now();
  if (busy.value) {
    pending = true;
    return;
  }
  busy.value = true;
  errorText.value = '';
  const programId = app.major?.programId;
  const requestedYear = year.value;
  try {
    const query = { year: requestedYear, ...(programId ? { programId } : {}) };
    const [marks, page] = await Promise.all([
      execute<'op079'>('op079', { query }),
      execute<'op075'>('op075', { query: { ...query, page: 1, pageSize: 20 } }),
    ]);
    if (disposed || year.value !== requestedYear || app.major?.programId !== programId) return;
    milestones.value = marks.items;
    notices.value = page.items;
    total.value = page.total;
    lastLoaded.value = new Date().toLocaleTimeString('zh-CN', {
      timeZone: 'Asia/Shanghai',
      hour12: false,
    });
  } catch (error) {
    errorText.value = msg(error, '资讯读取失败，请稍后重试');
  } finally {
    busy.value = false;
    if (pending && !disposed) {
      pending = false;
      void load();
    }
  }
}

function safeSource(url: string) {
  try {
    return ['https:', 'http:'].includes(new URL(url).protocol);
  } catch {
    return false;
  }
}

function onPointerDown(e: PointerEvent) {
  const el = track.value;
  if (!el) return;
  dragging.value = true;
  startX = e.clientX;
  startLeft = el.scrollLeft;
  el.setPointerCapture?.(e.pointerId);
}
function onPointerMove(e: PointerEvent) {
  const el = track.value;
  if (!el || !dragging.value) return;
  el.scrollLeft = startLeft - (e.clientX - startX);
}
function onPointerUp(e: PointerEvent) {
  if (!dragging.value) return;
  const el = track.value;
  dragging.value = false;
  el?.releasePointerCapture?.(e.pointerId);
}
function onWheel(e: WheelEvent) {
  const el = track.value;
  if (!el || !e.deltaY) return;
  if (el.scrollWidth <= el.clientWidth) return;
  e.preventDefault();
  el.scrollLeft += e.deltaY;
}

function refreshVisible() {
  if (!document.hidden) void load();
}
watch([year, () => app.major?.programId], () => {
  milestones.value = [];
  notices.value = [];
  total.value = 0;
  lastLoaded.value = '';
  void load();
});
onMounted(() => {
  void load();
  closeEvents = subscribeEvents((event) => {
    if (event.type === 'policy.updated') void load();
  }, refreshVisible);
  timer = window.setInterval(refreshVisible, 30000);
  window.addEventListener('focus', refreshVisible);
  document.addEventListener('visibilitychange', refreshVisible);
});
onUnmounted(() => {
  disposed = true;
  closeEvents?.();
  window.clearInterval(timer);
  window.removeEventListener('focus', refreshVisible);
  document.removeEventListener('visibilitychange', refreshVisible);
});
</script>

<template>
  <div class="news-page">
    <section class="card m11-card">
      <div class="card-heading">
        <h2>关键节点</h2>
        <span class="muted small">
          <select v-model="year" aria-label="报考年份">
            <option v-for="option in years" :key="option" :value="option">{{ option }} 年</option>
          </select>
          · 全国{{ app.major?.schoolName ? ` · ${app.major.schoolName}` : '' }}
        </span>
      </div>

      <p v-if="errorText" class="dash-error">{{ errorText }}</p>
      <p v-else-if="busy && !lastLoaded" class="muted small">正在读取关键节点…</p>

      <div class="tl-wrap">
        <div
          ref="track"
          class="tl-track"
          :class="{ dragging }"
          @pointerdown="onPointerDown"
          @pointermove="onPointerMove"
          @pointerup="onPointerUp"
          @pointercancel="onPointerUp"
          @wheel="onWheel"
        >
          <div class="tl-inner" :style="{ width: `${innerWidth}px` }">
            <div class="tl-line"></div>
            <div
              v-for="(n, i) in nodes"
              :key="n.id"
              class="tl-item"
              :class="n.state"
              :style="{ left: `${i * 296}px` }"
            >
              <span class="tl-dot"></span>
              <div class="tl-name">{{ n.name }}</div>
              <div class="tl-date">{{ n.range }}</div>
              <span class="tl-state">{{ n.stateText }}</span>
              <p v-if="n.source" class="tl-note">
                <a :href="n.source.url" target="_blank" rel="noopener noreferrer" @pointerdown.stop
                  >查看来源</a
                >
              </p>
            </div>
          </div>
        </div>
        <p class="tl-hint">
          <AppIcon name="arrow" :size="13" />
          按住时间轴左右拖动，查看更早或更晚的节点
        </p>
      </div>
    </section>

    <section class="card m11-card">
      <div class="card-heading">
        <h2>政策与院校通知</h2>
        <span class="muted small"
          >{{ total }} 条 · 按发布时间
          <button class="btn" type="button" :disabled="busy" @click="load">
            {{ busy ? '刷新中' : '刷新' }}
          </button></span
        >
      </div>

      <div v-if="notices.length" class="feed-scroll">
        <div v-for="(n, i) in notices" :key="n.id" class="feed-row">
          <span class="feed-tag" :class="`tag-${n.category}`">
            {{ categoryText[n.category] ?? n.category }}
          </span>
          <div class="feed-body">
            <div class="feed-title">
              <h3>{{ n.title }}</h3>
              <span v-if="i === 0" class="feed-latest">最新</span>
            </div>
            <div class="feed-meta">
              {{ fmt(n.publishedAt) }} ·
              {{ n.sources.map((s) => s.publisher).join('、') || '来源待补充' }}
            </div>
            <p class="feed-text">{{ n.content }}</p>
            <div v-if="n.sources.some((s) => safeSource(s.url))" class="feed-sources">
              <a
                v-for="source in n.sources.filter((s) => safeSource(s.url))"
                :key="source.url"
                :href="source.url"
                target="_blank"
                rel="noopener noreferrer"
                >查看原文（{{ source.publisher }}）
              </a>
            </div>
          </div>
        </div>
      </div>
      <div v-else-if="!busy" class="dash-empty">
        <h3>暂无通知</h3>
        <p>政策与院校通知发布后会显示在这里。</p>
      </div>

      <p class="feed-foot">
        显示最新 {{ notices.length }} 条。{{
          lastLoaded ? `列表更新于 ${lastLoaded}（北京时间）。` : ''
        }}
        报考时间以官方公告为准。
      </p>
    </section>
  </div>
</template>

<style scoped>
.news-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* 避开全局 .news-card 的 flex 规则 */
.m11-card {
  display: block;
}

.tl-wrap {
  position: relative;
  margin-top: 4px;
}
.tl-wrap::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  width: 40px;
  height: 138px;
  background: linear-gradient(270deg, #fff 10%, rgb(255 255 255 / 0));
  pointer-events: none;
}
.tl-track {
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: none;
  cursor: grab;
  -ms-overflow-style: none;
}
.tl-track::-webkit-scrollbar {
  height: 0;
}
.tl-track.dragging {
  cursor: grabbing;
  user-select: none;
}
.tl-inner {
  position: relative;
  height: 138px;
  margin: 0 4px;
}
.tl-line {
  position: absolute;
  top: 9px;
  left: 6px;
  right: 6px;
  height: 1px;
  background: #f0e9e5;
}
.tl-item {
  position: absolute;
  top: 10px;
  width: 280px;
  padding-top: 24px;
}
.tl-dot {
  position: absolute;
  top: -7px;
  left: 0;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: #fff;
  border: 2px solid #e3d6ce;
  box-sizing: border-box;
}
.tl-item.done .tl-dot {
  background: #f2ebe7;
  border-color: #e7dbd4;
}
.tl-item.now .tl-dot {
  background: var(--c-accent);
  border-color: var(--c-accent);
  box-shadow: 0 0 0 4px var(--c-accent-soft);
}
.tl-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--c-text);
  white-space: nowrap;
}
.tl-item.done .tl-name {
  color: #9f998d;
}
.tl-date {
  margin-top: 5px;
  font-size: 11.5px;
  color: var(--c-text-3);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.tl-state {
  display: inline-block;
  margin-top: 7px;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10.5px;
  background: #f8f7f5;
  color: #8495a3;
}
.tl-item.now .tl-state {
  background: var(--c-accent-soft);
  color: var(--c-accent-text);
}
.tl-note {
  margin: 7px 0 0;
  max-width: 250px;
  font-size: 11px;
  line-height: 1.55;
  color: #938b7d;
}
.tl-hint {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 10px 0 0;
  padding-top: 9px;
  border-top: 1px dashed #f4f1ef;
  font-size: 11px;
  color: #93a2ae;
}

.feed-scroll {
  max-height: min(560px, 65vh);
  overflow-y: auto;
  scrollbar-gutter: stable;
  scrollbar-width: thin;
  scrollbar-color: transparent transparent;
  transition: scrollbar-color 0.2s;
}
.feed-scroll:hover {
  scrollbar-color: rgb(178 160 150 / 55%) transparent;
}
.feed-scroll::-webkit-scrollbar {
  width: 6px;
}
.feed-scroll::-webkit-scrollbar-thumb {
  background: transparent;
  border-radius: 3px;
}
.feed-scroll:hover::-webkit-scrollbar-thumb {
  background: rgb(178 160 150 / 55%);
}
.feed-row {
  display: grid;
  grid-template-columns: 58px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
  padding: 14px 4px 14px 0;
  border-top: 1px solid #f7f3f1;
}
.feed-row:first-child {
  border-top: 0;
  padding-top: 8px;
}
.feed-body {
  display: grid;
  min-width: 0;
  gap: 5px;
}
.feed-tag {
  align-self: start;
  justify-self: start;
  padding: 1px 6px;
  border-radius: 5px;
  font-size: 10px;
  line-height: 1.6;
  white-space: nowrap;
}
.tag-admissionTicket {
  background: #f4ede9;
  color: #6c6254;
}
.tag-policy {
  background: #eef2ff;
  color: #be7b54;
}
.tag-exam {
  background: #fff7ed;
  color: #b45309;
}
.tag-registration {
  background: #f6f4f3;
  color: #48702b;
}
.tag-confirmation {
  background: #f0f9ff;
  color: #85441f;
}
.tag-schoolNotice {
  background: #f5f3ff;
  color: #d48253;
}
.feed-title {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
}
.feed-title h3 {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  font-weight: 600;
  color: var(--c-text);
  min-width: 0;
  overflow-wrap: anywhere;
}
.feed-latest {
  flex: none;
  padding: 0 6px;
  border-radius: 999px;
  background: #fff7ed;
  color: #b45309;
  font-size: 10px;
  line-height: 16px;
  border: 1px solid #fde3c8;
}
.feed-meta {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.5;
  color: #9aa6b1;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.feed-text {
  margin: 0;
  font-size: 12px;
  line-height: 1.65;
  color: #938b7d;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  overflow-wrap: anywhere;
}
.feed-sources {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 11.5px;
  line-height: 1.5;
}
.feed-sources a {
  max-width: 100%;
  color: #8c6149;
  overflow-wrap: anywhere;
  text-decoration: underline;
  text-underline-offset: 2px;
}
.feed-foot {
  margin: 10px 0 0;
  padding-top: 9px;
  border-top: 1px dashed #f4f1ef;
  font-size: 11px;
  color: #93a2ae;
  line-height: 1.6;
}

@media (max-width: 600px) {
  .feed-row {
    grid-template-columns: 44px minmax(0, 1fr);
    gap: 8px;
  }
  .feed-text {
    -webkit-line-clamp: 3;
  }
}
</style>
