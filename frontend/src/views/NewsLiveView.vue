<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { execute } from '../api/contract';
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
const milestoneNote: Record<string, string> = {
  registration: '材料核验（原网上确认）随报名一并提交，2027 年起不再设单独确认窗口。',
};

const year = computed(() => new Date().getFullYear() + 1);
const milestones = ref<Milestone[]>([]);
const notices = ref<Notice[]>([]);
const busy = ref(false);
const errorText = ref('');

const now = Date.now();

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}
function pad(n: number) {
  return String(n).padStart(2, '0');
}
function fmt(iso: string | null) {
  if (!iso) return '待公布';
  const d = new Date(iso);
  return `${d.getFullYear()}.${pad(d.getMonth() + 1)}.${pad(d.getDate())}`;
}
function fmtRange(startIso: string | null, endIso: string | null) {
  if (!startIso) return '待公布';
  if (!endIso) return fmt(startIso);
  const s = new Date(startIso);
  const e = new Date(endIso);
  const sameMonth = s.getFullYear() === e.getFullYear() && s.getMonth() === e.getMonth();
  return `${fmt(startIso)} – ${sameMonth ? pad(e.getDate()) : `${pad(e.getMonth() + 1)}.${pad(e.getDate())}`}`;
}

const nodes = computed(() =>
  [...milestones.value]
    .filter((m) => m.startsAt)
    .sort((a, b) => (a.startsAt ?? '').localeCompare(b.startsAt ?? ''))
    .map((m) => {
      const start = m.startsAt ? new Date(m.startsAt).getTime() : 0;
      const end = m.endsAt ? new Date(m.endsAt).getTime() : start;
      const state = end < now ? 'done' : start <= now ? 'now' : 'soon';
      return {
        id: m.id,
        name: milestoneText[m.type] ?? m.type,
        range: fmtRange(m.startsAt, m.endsAt),
        state,
        stateText:
          state === 'done'
            ? '已结束'
            : state === 'now'
              ? '进行中'
              : `${Math.ceil((start - now) / 86400000)} 天后开始`,
        note: m.type === 'registration' ? milestoneNote.registration : undefined,
      };
    }),
);

const innerWidth = computed(() => Math.max(0, nodes.value.length - 1) * 296 + 280);

async function load() {
  busy.value = true;
  errorText.value = '';
  const programId = app.major?.programId;
  try {
    const marks = await execute('op079', {
      query: { year: year.value, ...(programId ? { programId } : {}) },
    });
    milestones.value = marks.items;
    const page = await execute('op075', {
      query: { year: year.value, page: 1, pageSize: 20, ...(programId ? { programId } : {}) },
    });
    notices.value = page.items;
  } catch (error) {
    errorText.value = msg(error, '资讯读取失败，请稍后重试');
  } finally {
    busy.value = false;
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

onMounted(load);
</script>

<template>
  <div class="news-page">
    <section class="card m11-card">
      <div class="card-heading">
        <h2>关键节点</h2>
        <span class="muted small">{{ year }} 年 · 全国{{ app.major ? ` · 已关注院校` : '' }}</span>
      </div>

      <p v-if="errorText" class="dash-error">{{ errorText }}</p>
      <p v-else-if="busy && !nodes.length" class="muted small">正在读取关键节点…</p>

      <div v-if="nodes.length" class="tl-wrap">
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
              <p v-if="n.note" class="tl-note">{{ n.note }}</p>
            </div>
          </div>
        </div>
        <p class="tl-hint">
          <AppIcon name="arrow" :size="13" />
          按住时间轴左右拖动，查看更早或更晚的节点
        </p>
      </div>
      <div v-else-if="!busy && !errorText" class="dash-empty">
        <h3>还没有 {{ year }} 年的节点数据</h3>
        <p>节点由后台维护，公布后会自动出现在这里。</p>
      </div>
    </section>

    <section class="card m11-card">
      <div class="card-heading">
        <h2>政策与院校通知</h2>
        <span class="muted small">{{ notices.length }} 条 · 按发布时间</span>
      </div>

      <div v-if="notices.length" class="feed-scroll">
        <div v-for="(n, i) in notices" :key="n.id" class="feed-row">
          <span class="feed-tag" :class="`tag-${n.category}`">
            {{ categoryText[n.category] ?? n.category }}
          </span>
          <div>
            <div class="feed-title">
              <h3>{{ n.title }}</h3>
              <span v-if="i === 0" class="feed-latest">最新</span>
            </div>
            <div class="feed-meta">
              {{ n.publishedAt.slice(0, 10) }} ·
              {{ n.sources.map((s) => s.publisher).join('、') || '来源待补充' }}
            </div>
            <p class="feed-text">{{ n.content }}</p>
          </div>
        </div>
      </div>
      <div v-else-if="!busy" class="dash-empty">
        <h3>暂无通知</h3>
        <p>政策与院校通知发布后会显示在这里。</p>
      </div>

      <p class="feed-foot">
        院校通知按你关注的院校推送；未关注时只显示全国与所在地区的政策。超过 5
        条时列表内滚动，滚动条平时透明，悬停才显示。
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
  --row-h: 84px;
  max-height: calc(var(--row-h) * 5);
  overflow-y: auto;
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
  height: var(--row-h);
  box-sizing: border-box;
  padding: 10px 0;
  border-top: 1px solid #f7f3f1;
}
.feed-row:first-child {
  border-top: 0;
  padding-top: 2px;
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
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.feed-title h3 {
  margin: 0;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--c-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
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
  margin-top: 3px;
  font-size: 11px;
  color: #9aa6b1;
  font-variant-numeric: tabular-nums;
}
.feed-text {
  margin: 4px 0 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: #938b7d;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}
.feed-foot {
  margin: 10px 0 0;
  padding-top: 9px;
  border-top: 1px dashed #f4f1ef;
  font-size: 11px;
  color: #93a2ae;
  line-height: 1.6;
}
</style>
