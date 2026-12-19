<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { ExamAttempt, Paper } from '../api/generated';

const PAGE_SIZE = 20;
const route = useRoute();
const paperId = computed(() => queryText(route.query.paperId));
const paperVersionId = computed(() => queryText(route.query.paperVersionId));
const paper = ref<Paper | null>(null);
const items = ref<ExamAttempt[]>([]);
const total = ref(0);
const page = ref(1);
const loading = ref(false);
const errorText = ref('');

function queryText(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function message(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function pad(value: number): string {
  return String(value).padStart(2, '0');
}

function formatTime(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '—';
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function durationText(item: ExamAttempt): string {
  const started = Date.parse(item.startedAt);
  const submitted = Date.parse(item.submittedAt);
  if (!Number.isFinite(started) || !Number.isFinite(submitted) || submitted <= started) return '—';
  const minutes = Math.max(1, Math.round((submitted - started) / 60000));
  if (minutes < 60) return `${minutes} 分钟`;
  return `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分钟`;
}

function statusText(status: ExamAttempt['scoringStatus']): string {
  const labels: Record<ExamAttempt['scoringStatus'], string> = {
    queued: '等待评分',
    running: '评分中',
    completed: '已出分',
    failed_retryable: '可重试',
    failed: '评分失败',
  };
  return labels[status] ?? status;
}

function scoreText(item: ExamAttempt): string {
  if (item.totalScore !== null) return `${item.totalScore} / ${item.maxScore}`;
  return ['completed', 'queued', 'running'].includes(item.scoringStatus) ? '—' : '未出分';
}

async function load() {
  if (loading.value) return;
  if (!paperId.value || !paperVersionId.value) {
    errorText.value = '缺少试卷信息，请从模考页面点击“我的作答”进入。';
    items.value = [];
    total.value = 0;
    return;
  }
  loading.value = true;
  errorText.value = '';
  try {
    const data = await execute('op148', {
      path: { id: paperId.value },
      query: { paperVersionId: paperVersionId.value, page: page.value, pageSize: PAGE_SIZE },
    });
    paper.value = data.paper;
    items.value = data.items;
    total.value = data.total;
  } catch (error) {
    items.value = [];
    total.value = 0;
    errorText.value = message(error, '考试记录读取失败，请稍后重试');
  } finally {
    loading.value = false;
  }
}

function changePage(next: number) {
  if (next < 1 || next * PAGE_SIZE - PAGE_SIZE >= total.value) return;
  page.value = next;
  void load();
}

watch(
  [paperId, paperVersionId],
  () => {
    page.value = 1;
    void load();
  },
  { immediate: true },
);
</script>

<template>
  <div class="page-heading">
    <div>
      <RouterLink to="/exams" class="hub-back">← 返回模考与估分</RouterLink>
      <h1>我的作答</h1>
      <p class="muted">
        {{
          paper
            ? `${paper.title} · ${paper.year} · 满分 ${paper.maxScore}`
            : '查看这套试卷的每一次作答记录'
        }}
      </p>
    </div>
    <span class="date-label">{{ loading ? '加载中…' : `${total} 次作答` }}</span>
  </div>

  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>模考与估分<span class="strip-sep">·</span>我的作答
    </div>
    <div class="strip-right">{{ paper?.title ?? '考试记录' }}</div>
  </div>

  <section class="card records-card">
    <div class="card-heading">
      <h2>考试记录</h2>
      <span class="muted small">按交卷时间倒序</span>
    </div>

    <p v-if="errorText" class="dash-error">{{ errorText }}</p>
    <p v-if="loading" class="dash-empty">正在读取考试记录…</p>
    <div v-else-if="!items.length && !errorText" class="dash-empty">
      <h3>还没有作答记录</h3>
      <p>完成并提交这套试卷后，每一次的成绩都会保存在这里。</p>
      <RouterLink to="/exams" class="btn secondary">去考试</RouterLink>
    </div>

    <div v-else class="attempt-list">
      <RouterLink
        v-for="item in items"
        :key="item.sessionId"
        class="attempt-row"
        :to="{
          name: 'exam-record-detail',
          params: { id: item.sessionId },
          query: { paperId, paperVersionId },
        }"
      >
        <div class="attempt-main">
          <div class="attempt-title">{{ formatTime(item.submittedAt) }} 交卷</div>
          <div class="attempt-meta">
            开始 {{ formatTime(item.startedAt) }} · 用时 {{ durationText(item) }} · 已答
            {{ item.answeredCount }}/{{ item.questionCount }}
          </div>
        </div>
        <div class="attempt-score">
          <b>{{ scoreText(item) }}</b>
          <span>{{ statusText(item.scoringStatus) }}</span>
        </div>
        <span class="attempt-arrow">查看详情 →</span>
      </RouterLink>
    </div>

    <div v-if="total > PAGE_SIZE" class="records-pager">
      <button class="btn secondary" :disabled="loading || page <= 1" @click="changePage(page - 1)">
        上一页
      </button>
      <span class="muted small">{{ page }} / {{ Math.ceil(total / PAGE_SIZE) }}</span>
      <button
        class="btn secondary"
        :disabled="loading || page * PAGE_SIZE >= total"
        @click="changePage(page + 1)"
      >
        下一页
      </button>
    </div>
  </section>
</template>

<style scoped>
.records-card {
  margin-bottom: 18px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.attempt-list {
  display: flex;
  flex-direction: column;
}
.attempt-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto 92px;
  gap: 16px;
  align-items: center;
  padding: 13px 4px;
  color: inherit;
  text-decoration: none;
  border-top: 1px solid #f1f2f4;
  border-radius: 8px;
  transition:
    background 0.18s ease,
    transform 0.18s ease;
}
.attempt-row:first-child {
  border-top: 0;
}
.attempt-row:hover {
  background: #faf6f3;
  transform: translateX(2px);
}
.attempt-main {
  min-width: 0;
}
.attempt-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}
.attempt-meta {
  margin-top: 3px;
  font-size: 11px;
  color: var(--c-muted);
}
.attempt-score {
  text-align: right;
}
.attempt-score b {
  display: block;
  font-size: 15px;
  font-variant-numeric: tabular-nums;
  color: var(--c-text);
}
.attempt-score span {
  display: block;
  margin-top: 2px;
  font-size: 10px;
  color: var(--c-muted-2);
}
.attempt-arrow {
  font-size: 11px;
  color: #a57051;
  text-align: right;
  white-space: nowrap;
}
.records-pager {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 14px;
}
@media (max-width: 760px) {
  .attempt-row {
    grid-template-columns: minmax(0, 1fr) auto;
  }
  .attempt-arrow {
    display: none;
  }
}
</style>
