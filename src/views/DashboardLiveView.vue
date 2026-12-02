<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useAppStore } from '../stores/app';
import { execute, type OperationId } from '../api/contract';
import { backend } from '../api/backend';
import { localDate } from '../domain/logic';
import {
  PUBLIC_SUBJECTS,
  resolveSubjectTree,
  type PublicSubjectKey,
} from '../domain/live-subjects';
import type {
  KnowledgeRecommendations,
  KnowledgeTree,
  MasteryEstimates,
  TrainingSequencePage,
} from '../api/generated';
import ChartPanel from '../components/ChartPanel.vue';
import AppIcon from '../components/AppIcon.vue';

interface CurvePoint {
  date: string;
  studyMinutes: number;
  correctRate: number | null;
  attemptCount: number;
}

interface DashboardData {
  from: string;
  to: string;
  timezone: string;
  studyMinutes: number;
  focus: number | null;
  correctRate: number | null;
  attemptCount: number;
  curve: CurvePoint[];
  algorithmVersion: string;
}

interface RadarItem {
  knowledgeId: string;
  name: string;
  mastery: number | null;
  sampleCount: number;
}

interface RadarData {
  subjectId: string;
  from: string;
  to: string;
  items: RadarItem[];
  algorithmVersion: string;
}

interface WeeklyReport {
  weekStart: string;
  timezone: string;
  status: string;
  studyMinutes: number;
  correctRate: number | null;
  summary: string | null;
  suggestions: string[];
  algorithmVersion: string;
  generatedAt: string | null;
}

const app = useAppStore();

const days = ref(7);
const loading = ref(true);
const error = ref('');
const dashboard = ref<DashboardData | null>(null);
const weekly = ref<WeeklyReport | null>(null);

const subjectKey = ref<PublicSubjectKey>('politics');
const subjectTree = ref<KnowledgeTree | null>(null);
const subjectError = ref('');
const subjectLoading = ref(false);

const radar = ref<RadarData | null>(null);
const radarLoading = ref(false);
const radarError = ref('');

const mastery = ref<MasteryEstimates | null>(null);
const masteryLoading = ref(false);
const masteryError = ref('');

const recommendations = ref<KnowledgeRecommendations | null>(null);
const recommendationLoading = ref(false);
const recommendationError = ref('');

const sequence = ref<TrainingSequencePage | null>(null);
const sequenceLoading = ref(false);
const sequenceError = ref('');
const sequencePage = ref(1);
const sequenceAsOf = ref<string | undefined>(undefined);
const sequencePageSize = 10;

const saving = ref(false);
const saveError = ref('');
const savedMinutes = ref<number | null>(null);
const form = ref({
  type: 'reading',
  startAt: '',
  endAt: '',
  focus: '',
});

const typeOptions = [
  { value: 'reading', text: '阅读学习' },
  { value: 'practice', text: '刷题练习' },
  { value: 'qa', text: 'AI 答疑' },
  { value: 'mockExam', text: '模拟考试' },
  { value: 'interview', text: '复试训练' },
];

const sourceText: Record<string, string> = {
  model: '模型预测',
  blend: '模型 + 规则融合',
  bandit: 'Bandit 推荐',
  greedy: '贪心兜底',
  rule: '规则兜底',
};

const nodeNames = computed(() => {
  const map = new Map<string, string>();
  for (const node of subjectTree.value?.nodes ?? []) map.set(node.id, node.name);
  return map;
});

const masteredItems = computed(() => {
  const items = [...(mastery.value?.items ?? [])];
  return items.sort((a, b) => {
    if (a.mastery === null && b.mastery === null) return a.sampleCount - b.sampleCount;
    if (a.mastery === null) return 1;
    if (b.mastery === null) return -1;
    return a.mastery - b.mastery;
  });
});

const assessedCount = computed(
  () => (mastery.value?.items ?? []).filter((item) => item.mastery !== null).length,
);

const nodeName = (id: string) => nodeNames.value.get(id) ?? `知识点 ${id.slice(0, 8)}`;

function today(): string {
  return localDate(new Date());
}

function minusDays(date: string, count: number): string {
  const d = new Date(`${date}T00:00:00`);
  d.setDate(d.getDate() - count);
  return localDate(d);
}

function mondayOfWeek(date: string): string {
  const d = new Date(`${date}T00:00:00`);
  const weekday = (d.getDay() + 6) % 7;
  d.setDate(d.getDate() - weekday);
  return localDate(d);
}

function hours(minutes: number): string {
  if (!minutes) return '0';
  return (minutes / 60).toFixed(1);
}

function percent(value: number | null | undefined): string {
  return value === null || value === undefined ? '—' : `${Math.round(value * 100)}`;
}

function ratio(value: number | null | undefined): string {
  return value === null || value === undefined ? '—' : value.toFixed(2);
}

function localTime(offsetMinutes: number): string {
  const d = new Date(Date.now() + offsetMinutes * 60000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function clock(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function seconds(ms: number | null | undefined): string {
  if (ms === null || ms === undefined) return '—';
  if (ms < 1000) return `${ms} ms`;
  return `${Math.round(ms / 1000)} 秒`;
}

function statusText(status: string): string {
  return { answered: '已作答', skipped: '跳过', unanswered: '未作答' }[status] ?? status;
}

function difficultyText(value: string | null | undefined): string {
  if (!value) return '—';
  return { easy: '简单', medium: '中等', hard: '较难' }[value] ?? value;
}

function message(error: unknown, fallback: string): string {
  return error instanceof Error ? error.message : fallback;
}

const rangeText = computed(() => {
  if (!dashboard.value) return '';
  return `近 ${days.value} 天 · 学习 ${hours(dashboard.value.studyMinutes)} 小时`;
});

const stripRight = computed(() => {
  if (loading.value) return '正在读取学习数据…';
  if (error.value) return '数据读取失败，可稍后重试';
  return rangeText.value;
});

const trendOption = computed(() => {
  const curve = dashboard.value?.curve || [];
  return {
    color: ['#4c9caa'],
    tooltip: { trigger: 'axis' },
    grid: { left: 35, right: 15, top: 20, bottom: 25 },
    xAxis: {
      type: 'category',
      data: curve.map((p) => p.date.slice(5)),
      axisLine: { lineStyle: { color: '#E5E7EB' } },
      axisTick: { show: false },
      axisLabel: { color: '#6B7280', fontSize: 10 },
    },
    yAxis: {
      type: 'value',
      name: '分钟',
      nameTextStyle: { color: '#6B7280', fontSize: 10 },
      axisLabel: { color: '#6B7280', fontSize: 10 },
      splitLine: { lineStyle: { color: '#F9FAFB', type: 'dashed' } },
    },
    series: [
      {
        type: 'line',
        smooth: true,
        symbolSize: 5,
        areaStyle: { color: '#eaf5f5' },
        data: curve.map((p) => p.studyMinutes),
      },
    ],
  };
});

const radarOption = computed(() => {
  const items = radar.value?.items || [];
  return {
    color: ['#4c9caa'],
    radar: {
      indicator: items.map((i) => ({ name: i.name, max: 100 })),
      axisName: { color: '#6B7280', fontSize: 11 },
      splitNumber: 3,
      splitLine: { lineStyle: { color: '#F3F4F6' } },
      splitArea: { areaStyle: { color: ['#FFFFFF', '#FBFBFE'] } },
      radius: '65%',
    },
    series: [
      {
        type: 'radar',
        symbolSize: 4,
        lineStyle: { width: 2 },
        data: [
          {
            value: items.map((i) => (i.mastery === null ? 0 : Math.round(i.mastery * 100))),
            areaStyle: { color: 'rgba(79, 70, 229, 0.14)' },
          },
        ],
      },
    ],
  };
});

const weeklySummary = computed(() => weekly.value?.summary || '本周还没有生成学习周报。');
const weeklySuggestions = computed(() => weekly.value?.suggestions || []);

async function loadDashboard(): Promise<void> {
  loading.value = true;
  error.value = '';
  const to = today();
  const from = minusDays(to, days.value - 1);
  try {
    const data = (await execute('op072' as OperationId, {
      query: { from, to, timezone: 'Asia/Shanghai' },
    })) as DashboardData;
    dashboard.value = data;
  } catch (e) {
    error.value = message(e, '学习数据读取失败');
  } finally {
    loading.value = false;
  }
}

async function loadWeekly(): Promise<void> {
  try {
    const data = (await execute('op074' as OperationId, {
      query: { weekStart: mondayOfWeek(today()), timezone: 'Asia/Shanghai' },
    })) as WeeklyReport;
    weekly.value = data;
  } catch {
    weekly.value = null;
  }
}

async function loadRadar(): Promise<void> {
  const subjectId = subjectTree.value?.subjectId;
  if (!subjectId) {
    radar.value = null;
    return;
  }
  radarLoading.value = true;
  radarError.value = '';
  try {
    const to = today();
    const data = (await execute('op073' as OperationId, {
      query: { subjectId, from: minusDays(to, 29), to },
    })) as RadarData;
    radar.value = data;
  } catch (e) {
    radarError.value = message(e, '薄弱点读取失败');
    radar.value = null;
  } finally {
    radarLoading.value = false;
  }
}

async function loadMastery(): Promise<void> {
  const subjectId = subjectTree.value?.subjectId;
  if (!subjectId) {
    mastery.value = null;
    return;
  }
  masteryLoading.value = true;
  masteryError.value = '';
  try {
    mastery.value = await backend.masteryEstimates(subjectId);
  } catch (e) {
    masteryError.value = message(e, '掌握度估计读取失败');
    mastery.value = null;
  } finally {
    masteryLoading.value = false;
  }
}

async function loadRecommendations(): Promise<void> {
  const subjectId = subjectTree.value?.subjectId;
  if (!subjectId) {
    recommendations.value = null;
    return;
  }
  recommendationLoading.value = true;
  recommendationError.value = '';
  try {
    recommendations.value = await backend.recommendations(subjectId);
  } catch (e) {
    recommendationError.value = message(e, '推荐练习读取失败');
    recommendations.value = null;
  } finally {
    recommendationLoading.value = false;
  }
}

async function loadSequence(page = 1): Promise<void> {
  sequenceLoading.value = true;
  sequenceError.value = '';
  try {
    const subjectId = subjectTree.value?.subjectId;
    const data = await backend.trainingSequence(
      subjectId,
      page,
      sequencePageSize,
      page === 1 ? undefined : sequenceAsOf.value,
    );
    sequence.value = data;
    sequencePage.value = data.page;
    sequenceAsOf.value = data.asOf;
  } catch (e) {
    sequenceError.value = message(e, '训练序列读取失败');
    sequence.value = null;
  } finally {
    sequenceLoading.value = false;
  }
}

async function loadSubjectScope(): Promise<void> {
  subjectLoading.value = true;
  subjectError.value = '';
  radar.value = null;
  mastery.value = null;
  recommendations.value = null;
  try {
    subjectTree.value = await resolveSubjectTree(subjectKey.value);
  } catch (e) {
    subjectTree.value = null;
    subjectError.value = message(e, '学科知识体系读取失败');
    subjectLoading.value = false;
    return;
  }
  subjectLoading.value = false;
  await Promise.all([loadRadar(), loadMastery(), loadRecommendations(), loadSequence(1)]);
}

function setDays(value: number): void {
  if (days.value === value) return;
  days.value = value;
  void loadDashboard();
  void loadWeekly();
}

function refreshAll(): void {
  void loadDashboard();
  void loadWeekly();
  void loadSubjectScope();
}

async function saveEvent(): Promise<void> {
  saveError.value = '';
  savedMinutes.value = null;
  const start = new Date(form.value.startAt);
  const end = new Date(form.value.endAt);
  if (Number.isNaN(start.getTime()) || Number.isNaN(end.getTime())) {
    saveError.value = '请填写开始与结束时间';
    return;
  }
  if (end.getTime() <= start.getTime()) {
    saveError.value = '结束时间需要晚于开始时间';
    return;
  }
  if (start.getTime() > Date.now() || end.getTime() > Date.now()) {
    saveError.value = '学习时间不能晚于当前时间';
    return;
  }
  const focusRaw = form.value.focus.trim();
  let focusSelfReport: number | null = null;
  if (focusRaw) {
    const parsed = Number(focusRaw);
    if (Number.isNaN(parsed) || parsed < 0 || parsed > 1) {
      saveError.value = '专注自评需要是 0 到 1 之间的数字';
      return;
    }
    focusSelfReport = parsed;
  }
  saving.value = true;
  try {
    const result = (await execute(
      'op071' as OperationId,
      {
        body: {
          eventId: crypto.randomUUID(),
          type: form.value.type,
          startAt: start.toISOString(),
          endAt: end.toISOString(),
          taskId: null,
          focusSelfReport,
        },
      },
      { key: crypto.randomUUID() },
    )) as { effectiveMinutes: number };
    savedMinutes.value = result.effectiveMinutes;
    app.notify(`已记录一次学习，计入 ${result.effectiveMinutes} 分钟`);
    void loadDashboard();
    void loadWeekly();
  } catch (e) {
    saveError.value = message(e, '记录失败');
  } finally {
    saving.value = false;
  }
}

function onStudyRecorded(): void {
  void loadDashboard();
  void loadWeekly();
}

onMounted(() => {
  form.value.startAt = localTime(-60);
  form.value.endAt = localTime(-30);
  void loadDashboard();
  void loadWeekly();
  void loadSubjectScope();
  window.addEventListener('study-recorded', onStudyRecorded);
});

onBeforeUnmount(() => {
  window.removeEventListener('study-recorded', onStudyRecorded);
});
</script>

<template>
  <section class="dash-strip">
    <div>
      <span class="dash-strip-dot"></span>
      <b>{{ app.displayName }}</b
      >，今天也一起向前吧
      <span class="dash-strip-sep"></span>
      <span class="muted small">真实学习数据 · 一个月内可回看</span>
    </div>
    <div class="dash-strip-right">
      <span>{{ stripRight }}</span>
    </div>
  </section>

  <div class="dl-tabs" role="tablist" aria-label="数据范围">
    <button
      v-for="option in [7, 14, 30]"
      :key="option"
      class="dl-tab"
      :class="{ active: days === option }"
      type="button"
      @click="setDays(option)"
    >
      近 {{ option }} 天
    </button>
    <span class="spacer"></span>
    <button class="text-btn small" type="button" :disabled="loading" @click="refreshAll">
      刷新数据
    </button>
  </div>

  <div class="dash-kpi">
    <div class="dash-kpi-item">
      <p>累计学习时长</p>
      <b>{{ hours(dashboard?.studyMinutes || 0) }}<small>小时</small></b>
      <span>{{ dashboard?.from || '—' }} 至 {{ dashboard?.to || '—' }}</span>
    </div>
    <div class="dash-kpi-item">
      <p>练习正确率</p>
      <b>{{ percent(dashboard?.correctRate ?? null) }}<small>%</small></b>
      <span>累计 {{ dashboard?.attemptCount ?? 0 }} 次作答</span>
    </div>
    <div class="dash-kpi-item">
      <p>专注学习占比</p>
      <b>{{ percent(dashboard?.focus ?? null) }}<small>%</small></b>
      <span>来自学习记录里的专注自评</span>
    </div>
    <div class="dash-kpi-item">
      <p>数据口径</p>
      <b class="dl-version">{{ dashboard?.algorithmVersion || '—' }}</b>
      <span>聚合口径与后台算法版本</span>
    </div>
  </div>

  <div v-if="error" class="notice">
    {{ error }}
    <button class="text-btn small" type="button" @click="loadDashboard">重试</button>
  </div>

  <section class="card dash-quick-row">
    <div class="card-heading">
      <h2>学习快捷入口</h2>
      <span class="muted small">从这里开始</span>
    </div>
    <div class="dash-quick">
      <RouterLink
        v-for="item in [
          { path: '/practice', icon: 'pen', title: '刷题练习' },
          { path: '/qa', icon: 'chat', title: 'AI 答疑' },
          { path: '/exams', icon: 'exam', title: '模考估分' },
          { path: '/planning', icon: 'calendar', title: '学习计划' },
        ]"
        :key="item.path"
        :to="item.path"
        class="dash-quick-link"
      >
        <span class="module-icon"><AppIcon :name="item.icon" :size="16" /></span>
        <span>{{ item.title }}</span>
        <AppIcon name="chevron" :size="14" />
      </RouterLink>
    </div>
  </section>

  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '学习工作台' },
      { id: 'secondary', label: '学习记录与设置' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>学习时长曲线</h2>
            <span class="muted small">近 {{ days }} 天 · 按天聚合</span>
          </div>
          <div v-if="loading" class="dash-empty-compact">正在读取学习数据…</div>
          <template v-else-if="dashboard && dashboard.studyMinutes > 0">
            <ChartPanel
              :option="trendOption"
              :summary="`近${days}天共学习${dashboard.studyMinutes}分钟，曲线按天展示有效学习时长。`"
            />
          </template>
          <div v-else class="dash-empty">
            <span class="dash-empty-icon"><AppIcon name="clock" :size="22" /></span>
            <b>这段时间还没有学习记录</b>
            <p>在页面里正常学习会自动计时并按段上报，也可以在右侧「记录一次学习」里补一条。</p>
            <RouterLink to="/practice" class="btn dash-empty-cta"
              >去刷几道题<AppIcon name="arrow" :size="15"
            /></RouterLink>
          </div>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>知识点掌握度</h2>
            <span class="muted small">
              {{
                mastery?.algorithmVersion ? `算法 ${mastery.algorithmVersion}` : '掌握度估计接口'
              }}
            </span>
          </div>
          <div class="dash-toolbar">
            <label class="field">
              <span>学科</span>
              <select v-model="subjectKey" :disabled="subjectLoading" @change="loadSubjectScope">
                <option v-for="item in PUBLIC_SUBJECTS" :key="item.key" :value="item.key">
                  {{ item.label }}
                </option>
              </select>
            </label>
            <span class="muted small">
              已评估 {{ assessedCount }} / {{ mastery?.items.length ?? 0 }} 个知识点
            </span>
            <span class="spacer"></span>
            <button
              class="text-btn small"
              type="button"
              :disabled="masteryLoading"
              @click="loadMastery"
            >
              重新估计
            </button>
          </div>
          <p v-if="subjectError" class="notice">{{ subjectError }}</p>
          <div v-else-if="masteryLoading" class="dash-empty-compact">正在估计掌握度…</div>
          <div v-else-if="masteryError" class="notice">
            {{ masteryError }}
            <button class="text-btn small" type="button" @click="loadMastery">重试</button>
          </div>
          <div v-else-if="!masteredItems.length" class="dash-empty">
            <span class="dash-empty-icon"><AppIcon name="target" :size="22" /></span>
            <b>这个学科还没有知识点估计</b>
            <p>先在「刷题与错题」里完成几道题，掌握度会跟着作答结果更新。</p>
          </div>
          <ul v-else class="mastery-list">
            <li v-for="item in masteredItems" :key="item.knowledgeId" class="mastery-item">
              <div class="mastery-head">
                <b>{{ nodeName(item.knowledgeId) }}</b>
                <span class="mastery-value">
                  {{ item.mastery === null ? '暂无样本' : `${percent(item.mastery)}%` }}
                </span>
              </div>
              <div class="mastery-track">
                <span
                  class="mastery-fill"
                  :class="{ empty: item.mastery === null }"
                  :style="{
                    width: item.mastery === null ? '0%' : `${Math.round(item.mastery * 100)}%`,
                  }"
                ></span>
              </div>
              <div class="mastery-meta">
                <span class="tag" :class="`src-${item.source}`">{{
                  sourceText[item.source] || item.source
                }}</span>
                <span>样本 {{ item.sampleCount }}</span>
                <span>置信度 {{ percent(item.confidence) }}%</span>
                <span>波动 {{ ratio(item.stddev) }}</span>
                <span>融合权重 {{ ratio(item.weight) }}</span>
                <span class="muted small">{{ item.modelVersion }}</span>
              </div>
            </li>
          </ul>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>推荐练习</h2>
            <span class="muted small">
              {{
                recommendations?.algorithmVersion
                  ? `算法 ${recommendations.algorithmVersion}`
                  : '推荐接口'
              }}
            </span>
          </div>
          <p v-if="recommendationLoading" class="dash-empty-compact">正在读取推荐练习…</p>
          <div v-else-if="recommendationError" class="notice">
            {{ recommendationError }}
            <button class="text-btn small" type="button" @click="loadRecommendations">重试</button>
          </div>
          <div v-else-if="!recommendations?.items.length" class="dash-empty">
            <span class="dash-empty-icon"><AppIcon name="sparkles" :size="22" /></span>
            <b>暂时没有可推荐的题</b>
            <p>题库或作答历史不足时不会给出推荐，先完成一组练习再来。</p>
          </div>
          <div v-else class="recommend-grid">
            <article
              v-for="item in recommendations.items"
              :key="`${item.questionVersionId}-${item.rank ?? 0}`"
              class="recommend-card"
            >
              <div class="recommend-head">
                <span class="recommend-rank">#{{ item.rank ?? '—' }}</span>
                <b>{{ nodeName(item.knowledgeId) }}</b>
                <span class="tag" :class="`src-${item.source}`">{{
                  sourceText[item.source] || item.source
                }}</span>
              </div>
              <p class="recommend-reason">{{ item.reason.message }}</p>
              <div class="recommend-meta">
                <span>置信度 {{ percent(item.confidence) }}%</span>
                <span
                  >UCB
                  {{
                    item.ucbScore === null || item.ucbScore === undefined
                      ? '—'
                      : item.ucbScore.toFixed(3)
                  }}</span
                >
                <span class="muted small">{{ item.modelVersion }}</span>
              </div>
              <RouterLink
                class="btn secondary small-btn"
                :to="{
                  path: '/practice',
                  query: { subject: subjectKey, knowledge: item.knowledgeId },
                }"
              >
                去练这道题
              </RouterLink>
            </article>
          </div>
        </section>
        <div class="dash-duo">
          <section class="card">
            <div class="card-heading">
              <h2>薄弱知识点雷达</h2>
              <span class="muted small">掌握度 = 1 - 错误率</span>
            </div>
            <div v-if="subjectLoading" class="dash-empty-compact">正在读取薄弱点…</div>
            <div v-else-if="radarLoading" class="dash-empty-compact">正在读取薄弱点…</div>
            <div v-else-if="radarError" class="notice">{{ radarError }}</div>
            <template v-else-if="radar && radar.items.length">
              <ChartPanel
                :option="radarOption"
                :summary="`${radar.items.length}个知识点的掌握度雷达，样本不足的知识点按0处理。`"
              />
            </template>
            <div v-else class="dash-empty">
              <span class="dash-empty-icon"><AppIcon name="target" :size="22" /></span>
              <b>这个学科还没有作答样本</b>
              <p>做几道这个学科的题，掌握度才会被计算。</p>
              <RouterLink to="/practice" class="btn secondary dash-empty-cta-sm">去练习</RouterLink>
            </div>
          </section>

          <section class="card">
            <div class="card-heading">
              <h2>本周学习报告</h2>
              <span class="tag">{{
                weekly === null
                  ? '待生成'
                  : weekly.status === 'completed'
                    ? '已生成'
                    : weekly.status === 'failed_retryable'
                      ? '生成失败'
                      : '生成中'
              }}</span>
            </div>
            <p class="muted small">
              本周累计学习 <strong>{{ hours(weekly?.studyMinutes || 0) }}</strong> 小时，正确率
              {{ percent(weekly?.correctRate ?? null) }}%。
            </p>
            <p class="dl-report">{{ weeklySummary }}</p>
            <ul v-if="weeklySuggestions.length" class="dash-steps">
              <li v-for="(item, index) in weeklySuggestions" :key="index">{{ item }}</li>
            </ul>
            <p class="muted small space-top">
              报告由后台按周聚合生成；未到生成时间会返回 pending。
            </p>
          </section>
        </div>
        <section class="card">
          <div class="card-heading">
            <h2>训练序列</h2>
            <span class="muted small">
              共 {{ sequence?.total ?? 0 }} 条 · 第 {{ sequence?.page ?? 1 }} 页
            </span>
          </div>
          <div v-if="sequenceLoading" class="dash-empty-compact">正在读取训练序列…</div>
          <div v-else-if="sequenceError" class="notice">
            {{ sequenceError }}
            <button class="text-btn small" type="button" @click="loadSequence(sequencePage)">
              重试
            </button>
          </div>
          <div v-else-if="!sequence?.items.length" class="dash-empty">
            <b>还没有训练记录</b>
            <p>练习作答与已完成评分的模考会按时间进入训练序列。</p>
          </div>
          <div v-else class="sequence-wrap">
            <table class="sequence-table">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>来源</th>
                  <th>知识点</th>
                  <th>难度</th>
                  <th>状态</th>
                  <th>结果</th>
                  <th>得分</th>
                  <th>耗时</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in sequence.items" :key="item.eventId">
                  <td>{{ clock(item.scoredAt || item.createdAt) }}</td>
                  <td>{{ item.source === 'exam' ? '模考' : '练习' }}</td>
                  <td>{{ item.knowledgeId ? nodeName(item.knowledgeId) : '未关联知识点' }}</td>
                  <td>{{ difficultyText(item.difficultyGrade) }}</td>
                  <td>{{ statusText(item.status) }}</td>
                  <td>
                    <span v-if="item.correct === null" class="muted small">待评分</span>
                    <span v-else :class="item.correct ? 'seq-right' : 'seq-wrong'">
                      {{ item.correct ? '正确' : '错误' }}
                    </span>
                  </td>
                  <td>
                    {{ item.score === null ? '—' : `${item.score} / ${item.maxScore ?? '—'}` }}
                  </td>
                  <td>{{ seconds(item.durationMs) }}</td>
                </tr>
              </tbody>
            </table>
            <div class="sequence-actions">
              <button
                class="btn secondary small-btn"
                type="button"
                :disabled="sequenceLoading || (sequence?.page ?? 1) <= 1"
                @click="loadSequence((sequence?.page ?? 1) - 1)"
              >
                上一页
              </button>
              <button
                class="btn secondary small-btn"
                type="button"
                :disabled="
                  sequenceLoading ||
                  (sequence?.page ?? 1) * (sequence?.pageSize ?? 10) >= (sequence?.total ?? 0)
                "
                @click="loadSequence((sequence?.page ?? 1) + 1)"
              >
                下一页
              </button>
            </div>
          </div>
        </section>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card">
          <div class="card-heading">
            <h2>记录一次学习</h2>
            <button
              class="text-btn small"
              type="button"
              @click="
                form.startAt = localTime(-60);
                form.endAt = localTime(0);
              "
            >
              用最近一小时
            </button>
          </div>
          <form class="dl-form" @submit.prevent="saveEvent">
            <div class="dl-field">
              <label for="dl-type">训练类型</label>
              <select id="dl-type" v-model="form.type" class="dl-input">
                <option v-for="item in typeOptions" :key="item.value" :value="item.value">
                  {{ item.text }}
                </option>
              </select>
            </div>
            <div class="dl-field">
              <label for="dl-start">开始时间</label>
              <input id="dl-start" v-model="form.startAt" class="dl-input" type="datetime-local" />
            </div>
            <div class="dl-field">
              <label for="dl-end">结束时间</label>
              <input id="dl-end" v-model="form.endAt" class="dl-input" type="datetime-local" />
            </div>
            <div class="dl-field">
              <label for="dl-focus">专注自评（0–1，可选）</label>
              <input
                id="dl-focus"
                v-model="form.focus"
                class="dl-input"
                inputmode="decimal"
                placeholder="例如 0.8"
              />
            </div>
            <p v-if="saveError" class="dl-error">{{ saveError }}</p>
            <p v-if="savedMinutes !== null" class="dl-ok">
              已记录，本次计入 {{ savedMinutes }} 分钟。
            </p>
            <button class="btn" type="submit" :disabled="saving">
              {{ saving ? '正在记录…' : '记录一次学习' }}
            </button>
            <p class="muted small">单条记录不超过 24 小时；重叠时段会去重后计入。</p>
          </form>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>数据说明</h2>
          </div>
          <p class="muted small">
            本页所有数字来自学习数据仪表盘、掌握度、推荐与训练序列接口，按中国标准时间聚合；没有样本的指标显示「—」，不做估算。
          </p>
          <p class="muted small">聚合口径：{{ dashboard?.algorithmVersion || '—' }}</p>
          <p class="muted small">掌握度算法：{{ mastery?.algorithmVersion || '—' }}</p>
          <p class="muted small">推荐算法：{{ recommendations?.algorithmVersion || '—' }}</p>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.mastery-list {
  margin: 4px 0 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 12px;
}
.mastery-item {
  padding: 10px 12px;
  border: 1px solid #eef0f4;
  border-radius: 10px;
  background: #fdfdfd;
}
.mastery-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  font-size: 12.5px;
  color: #1f2937;
}
.mastery-value {
  font-weight: 600;
  color: #0f766e;
  font-size: 12px;
}
.mastery-track {
  height: 7px;
  margin: 7px 0 8px;
  border-radius: 999px;
  background: #eef2f4;
  overflow: hidden;
}
.mastery-fill {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #7fd1c9, #3f9c95);
  transition: width 0.4s ease;
}
.mastery-fill.empty {
  background: #e5e7eb;
}
.mastery-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 10.5px;
  color: #6b7280;
}
.tag.src-model,
.tag.src-blend {
  color: #0f766e;
  background: #ecfdf5;
  border-color: #bbf7d0;
}
.tag.src-bandit {
  color: #7c3aed;
  background: #f5f3ff;
  border-color: #ddd6fe;
}
.tag.src-greedy,
.tag.src-rule {
  color: #b45309;
  background: #fffbeb;
  border-color: #fde68a;
}
.recommend-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: 12px;
}
.recommend-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid #eef0f4;
  border-radius: 12px;
  background: #fff;
}
.recommend-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: #1f2937;
}
.recommend-rank {
  flex: 0 0 auto;
  font-size: 10.5px;
  font-weight: 600;
  color: #0f766e;
  background: #ecfdf5;
  border-radius: 999px;
  padding: 1px 7px;
}
.recommend-reason {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.7;
  color: #4b5563;
}
.recommend-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 10.5px;
  color: #6b7280;
}
.small-btn {
  align-self: flex-start;
  font-size: 11.5px;
  padding: 5px 10px;
}
.sequence-wrap {
  overflow-x: auto;
}
.sequence-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 11.5px;
  color: #374151;
}
.sequence-table th,
.sequence-table td {
  padding: 8px 10px;
  border-bottom: 1px solid #f1f3f6;
  text-align: left;
  white-space: nowrap;
}
.sequence-table th {
  font-weight: 600;
  color: #6b7280;
  background: #fafbfc;
}
.seq-right {
  color: #047857;
  font-weight: 600;
}
.seq-wrong {
  color: #b91c1c;
  font-weight: 600;
}
.sequence-actions {
  display: flex;
  gap: 10px;
  margin-top: 12px;
}
</style>
