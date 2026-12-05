<script setup lang="ts">
import { computed, ref } from 'vue';
import { notices } from '../data/demo';
import AppIcon from '../components/AppIcon.vue';

const track = ref<HTMLElement | null>(null);
const dragging = ref(false);
let startX = 0;
let startLeft = 0;

type NodeState = 'done' | 'now' | 'soon';
interface TimelineNode {
  name: string;
  startsAt: string;
  endsAt: string;
  note?: string;
}

const rawNodes: TimelineNode[] = [
  { name: '网上预报名', startsAt: '2026-10-09T09:00:00+08:00', endsAt: '2026-10-12T22:00:00+08:00' },
  {
    name: '正式报名',
    startsAt: '2026-10-15T09:00:00+08:00',
    endsAt: '2026-10-24T22:00:00+08:00',
    note: '材料核验（原网上确认）随报名一并提交，2027 年起不再设单独确认窗口。',
  },
  { name: '打印准考证', startsAt: '2026-12-09T00:00:00+08:00', endsAt: '2026-12-20T23:59:00+08:00' },
  { name: '初试', startsAt: '2026-12-19T08:30:00+08:00', endsAt: '2026-12-20T17:00:00+08:00' },
];

const now = Date.now();
const nodes = computed(() =>
  rawNodes.map((n) => {
    const start = new Date(n.startsAt).getTime();
    const end = new Date(n.endsAt).getTime();
    const state: NodeState = end < now ? 'done' : start <= now ? 'now' : 'soon';
    return {
      ...n,
      state,
      stateText:
        state === 'done'
          ? '已结束'
          : state === 'now'
            ? '进行中'
            : `${Math.ceil((start - now) / 86400000)} 天后开始`,
    };
  }),
);

const innerWidth = computed(() => Math.max(0, nodes.value.length - 1) * 296 + 280);

function pad(n: number) {
  return String(n).padStart(2, '0');
}
function fmt(iso: string) {
  const d = new Date(iso);
  return `${d.getFullYear()}.${pad(d.getMonth() + 1)}.${pad(d.getDate())}`;
}
function fmtRange(startIso: string, endIso: string) {
  const s = new Date(startIso);
  const e = new Date(endIso);
  const sameMonth = s.getFullYear() === e.getFullYear() && s.getMonth() === e.getMonth();
  return `${fmt(startIso)} – ${sameMonth ? pad(e.getDate()) : `${pad(e.getMonth() + 1)}.${pad(e.getDate())}`}`;
}

const toneOf: Record<string, string> = {
  报名提醒: 'reg',
  报名: 'reg',
  网上确认: 'confirm',
  确认: 'confirm',
  准考证: 'ticket',
  初试提醒: 'exam',
  考试: 'exam',
  院校政策: 'policy',
  政策: 'policy',
  院校通知: 'school',
};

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
</script>

<template>
  <div class="news-page">
    <section class="card m11-card">
      <div class="card-heading">
        <h2>关键节点</h2>
        <span class="muted small">2027 年 · 全国 · 演示数据</span>
      </div>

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
              :key="n.name"
              class="tl-item"
              :class="n.state"
              :style="{ left: `${i * 296}px` }"
            >
              <span class="tl-dot"></span>
              <div class="tl-name">{{ n.name }}</div>
              <div class="tl-date">{{ fmtRange(n.startsAt, n.endsAt) }}</div>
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
    </section>

    <section class="card m11-card">
      <div class="card-heading">
        <h2>政策与院校通知</h2>
        <span class="muted small">{{ notices.length }} 条 · 演示资料，非真实通知</span>
      </div>

      <div class="feed-scroll">
        <div v-for="(n, i) in notices" :key="n.id" class="feed-row">
          <span class="feed-tag" :class="`tag-${toneOf[n.category] ?? 'policy'}`">
            {{ n.category }}
          </span>
          <div>
            <div class="feed-title">
              <h3>{{ n.title }}</h3>
              <span v-if="i === 0" class="feed-latest">最新</span>
            </div>
            <div class="feed-meta">{{ n.date }} · {{ n.source }}</div>
            <p class="feed-text">{{ n.content }}</p>
          </div>
        </div>
      </div>

      <p class="feed-foot">
        演示数据不是真实通知。真实场景下院校通知按你关注的院校推送，未关注时只显示全国与所在地区的政策。超过
        5 条时列表内滚动，滚动条平时透明，悬停才显示。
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
  background: #e4ecf1;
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
  border: 2px solid #cddbe4;
  box-sizing: border-box;
}
.tl-item.done .tl-dot {
  background: #e6eef3;
  border-color: #d3e0e8;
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
  color: #8b96a1;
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
  background: #f4f7f9;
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
  color: #7b8895;
}
.tl-hint {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 10px 0 0;
  padding-top: 9px;
  border-top: 1px dashed #eef2f5;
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
  scrollbar-color: rgb(148 166 180 / 55%) transparent;
}
.feed-scroll::-webkit-scrollbar {
  width: 6px;
}
.feed-scroll::-webkit-scrollbar-thumb {
  background: transparent;
  border-radius: 3px;
}
.feed-scroll:hover::-webkit-scrollbar-thumb {
  background: rgb(148 166 180 / 55%);
}
.feed-row {
  display: grid;
  grid-template-columns: 58px minmax(0, 1fr);
  gap: 12px;
  height: var(--row-h);
  box-sizing: border-box;
  padding: 10px 0;
  border-top: 1px solid #f1f4f7;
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
.tag-ticket {
  background: #e8f4f5;
  color: #347e8c;
}
.tag-policy {
  background: #eef2ff;
  color: #4b54c7;
}
.tag-exam {
  background: #fff7ed;
  color: #b45309;
}
.tag-reg {
  background: #ecfdf5;
  color: #047857;
}
.tag-confirm {
  background: #f0f9ff;
  color: #0369a1;
}
.tag-school {
  background: #f5f3ff;
  color: #7c3aed;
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
  color: #7b8895;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}
.feed-foot {
  margin: 10px 0 0;
  padding-top: 9px;
  border-top: 1px dashed #eef2f5;
  font-size: 11px;
  color: #93a2ae;
  line-height: 1.6;
}
</style>