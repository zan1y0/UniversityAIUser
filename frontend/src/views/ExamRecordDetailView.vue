<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { scoringRubricLabel } from '../domain/scoring';
import type { ExamAttemptPage, ExamResult, ExamSession, Paper, Ranking } from '../api/generated';

const route = useRoute();
const recordId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''));
const paperId = computed(() => queryText(route.query.paperId));
const paperVersionId = computed(() => queryText(route.query.paperVersionId));
const result = ref<ExamResult | null>(null);
const session = ref<ExamSession | null>(null);
const paper = ref<Paper | null>(null);
const ranking = ref<Ranking | null>(null);
const loading = ref(true);
const errorText = ref('');
let pollTimer = 0;
let disposed = false;

const pending = computed(() => ['queued', 'running'].includes(result.value?.scoringStatus ?? ''));
const answeredText = computed(() => {
  if (!session.value) return '—';
  const count = session.value.answers.filter((item) => item.answer !== null).length;
  return `${count}/${session.value.questions.length}`;
});
const backQuery = computed<Record<string, string>>(() => {
  const query: Record<string, string> = {};
  if (paperId.value) query.paperId = paperId.value;
  const versionId = paperVersionId.value || result.value?.paperVersionId;
  if (versionId) query.paperVersionId = versionId;
  return query;
});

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

function statusText(status: ExamResult['scoringStatus']): string {
  const labels: Record<ExamResult['scoringStatus'], string> = {
    queued: '等待评分',
    running: '评分中',
    completed: '已出分',
    failed_retryable: '可重试',
    failed: '评分失败',
  };
  return labels[status] ?? status;
}

function clearPoll() {
  if (pollTimer) {
    window.clearTimeout(pollTimer);
    pollTimer = 0;
  }
}

function schedulePoll() {
  if (pollTimer || disposed) return;
  pollTimer = window.setTimeout(() => {
    pollTimer = 0;
    void refreshResult();
  }, 1800);
}

async function loadRanking() {
  if (!paperId.value || !result.value) return;
  try {
    ranking.value = await execute('op063', {
      path: { id: paperId.value },
      query: { paperVersionId: result.value.paperVersionId },
    });
  } catch {
    ranking.value = null;
  }
}

async function refreshResult() {
  if (!recordId.value || disposed) return;
  try {
    const current = await execute('op062', { path: { id: recordId.value } });
    if (disposed) return;
    const wasCompleted = result.value?.scoringStatus === 'completed';
    result.value = current;
    if (current.scoringStatus === 'completed' && !wasCompleted) await loadRanking();
    if (['queued', 'running'].includes(current.scoringStatus)) schedulePoll();
  } catch {
    /* 轮询失败时保留已显示的成绩，下一次进入页面会重新读取。 */
  }
}

async function load() {
  clearPoll();
  if (!recordId.value) {
    loading.value = false;
    errorText.value = '缺少作答记录 ID。';
    return;
  }
  loading.value = true;
  errorText.value = '';
  result.value = null;
  session.value = null;
  paper.value = null;
  ranking.value = null;
  try {
    const current = await execute('op062', { path: { id: recordId.value } });
    if (disposed) return;
    result.value = current;

    try {
      session.value = await execute('op059', { path: { id: recordId.value } });
    } catch {
      session.value = null;
    }

    if (paperId.value) {
      try {
        const metadata = await execute('op148', {
          path: { id: paperId.value },
          query: { paperVersionId: current.paperVersionId, page: 1, pageSize: 1 },
        });
        paper.value = (metadata as ExamAttemptPage).paper;
      } catch {
        paper.value = null;
      }
    }

    if (current.scoringStatus === 'completed') await loadRanking();
    if (['queued', 'running'].includes(current.scoringStatus)) schedulePoll();
  } catch (error) {
    errorText.value = message(error, '作答详情读取失败，请稍后重试');
  } finally {
    loading.value = false;
  }
}

watch([recordId, paperId], () => void load(), { immediate: true });

onBeforeUnmount(() => {
  disposed = true;
  clearPoll();
});
</script>

<template>
  <div class="page-heading">
    <div>
      <RouterLink :to="{ name: 'exams-records', query: backQuery }" class="hub-back">
        ← 返回我的作答
      </RouterLink>
      <h1>作答详情</h1>
      <p class="muted">
        {{ paper ? paper.title : '查看本次模考的详细成绩' }}
        <template v-if="session?.submittedAt">
          · {{ formatTime(session.submittedAt) }} 交卷
        </template>
      </p>
    </div>
    <span class="date-label">{{ result ? statusText(result.scoringStatus) : '加载中…' }}</span>
  </div>

  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>模考与估分<span class="strip-sep">·</span>作答详情
    </div>
    <div class="strip-right">
      <template v-if="session?.submittedAt">{{ formatTime(session.submittedAt) }} 交卷</template>
      <template v-else>历史记录</template>
    </div>
  </div>

  <section v-if="loading" class="card">
    <p class="dash-empty">正在读取作答详情…</p>
  </section>

  <section v-else-if="errorText" class="card">
    <p class="dash-error">{{ errorText }}</p>
    <div class="dash-toolbar">
      <button class="btn secondary" type="button" @click="load">重新加载</button>
    </div>
  </section>

  <template v-else-if="result">
    <section class="card">
      <div class="card-heading">
        <h2>本次成绩</h2>
        <span class="muted small">{{ scoringRubricLabel(result.rubricVersion) }}</span>
      </div>
      <div class="exam-result">
        <div class="score-circle">
          <b>{{ result.totalScore ?? '—' }}</b>
          <small>满分 {{ result.maxScore ?? '—' }}</small>
        </div>
        <ul class="rail-stats exam-stats">
          <li>
            <span>客观题</span><b>{{ result.objectiveScore ?? '—' }}</b>
          </li>
          <li>
            <span>主观题估算</span><b>{{ result.subjectiveEstimate ?? '—' }}</b>
          </li>
          <li>
            <span>已作答</span><b>{{ answeredText }}</b>
          </li>
          <li>
            <span>我的排名</span>
            <b>{{ ranking?.myRank ? `第 ${ranking.myRank} 名` : '—' }}</b>
          </li>
        </ul>
      </div>

      <p v-if="pending" class="dash-notice">评分尚未完成，页面会自动刷新成绩。</p>

      <div v-if="result.dimensions.length" class="dimension-list">
        <div v-for="dim in result.dimensions" :key="dim.name" class="dimension-row">
          <div class="dash-row-main">
            <div class="dash-row-title">{{ dim.name }}</div>
            <div class="dash-row-meta">{{ dim.feedback }}</div>
          </div>
          <span class="dimension-score">{{ dim.score }}/{{ dim.maxScore }}</span>
        </div>
      </div>
      <p v-else class="muted small">暂无维度明细。</p>
    </section>

    <section v-if="ranking?.items.length" class="card">
      <div class="card-heading">
        <h2>同卷匿名排名</h2>
        <span class="muted small">{{ ranking.sampleCount }} 人样本</span>
      </div>
      <div class="ranking-list">
        <div v-for="entry in ranking.items" :key="entry.rank" class="ranking-row">
          <div class="dash-row-main">
            <div class="dash-row-title">第 {{ entry.rank }} 名 · {{ entry.anonymousName }}</div>
            <div class="dash-row-meta">{{ formatTime(entry.submittedAt) }}</div>
          </div>
          <span class="ranking-score">{{ entry.score }} 分</span>
        </div>
      </div>
    </section>

    <div class="detail-actions">
      <RouterLink :to="{ name: 'exams-records', query: backQuery }" class="btn secondary">
        返回我的作答
      </RouterLink>
      <RouterLink to="/exams" class="btn">返回模考</RouterLink>
    </div>
  </template>
</template>

<style scoped>
.dash-error {
  margin: 8px 0 12px;
  font-size: 11.5px;
  color: #b91c1c;
}
.dimension-list,
.ranking-list {
  display: flex;
  flex-direction: column;
  margin-top: 12px;
}
.dimension-row,
.ranking-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 0;
  border-top: 1px solid #f1f2f4;
}
.dimension-row:first-child,
.ranking-row:first-child {
  border-top: 0;
}
.dimension-score,
.ranking-score {
  flex: none;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  color: var(--c-text);
}
.detail-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin: 4px 0 18px;
}
</style>
