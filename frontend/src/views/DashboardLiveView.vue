<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, ref } from 'vue';
import { useAppStore } from '../stores/app';
import { useCatalogStore } from '../stores/catalog';
import { execute, type OperationId } from '../api/contract';
import { analytics } from '../api/analytics';
import { localDate } from '../domain/logic';
import { modelVersionLabel } from '../domain/mastery';
import ChartPanel from '../components/ChartPanel.vue';
import AppIcon from '../components/AppIcon.vue';
import MasteryPanel from '../components/MasteryPanel.vue';
import RecommendationList from '../components/RecommendationList.vue';
import type { KnowledgeRecommendation, MasteryEstimate } from '../api/generated';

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
const catalog = useCatalogStore();

const days = ref(7);
const loading = ref(true);
const error = ref('');
const dashboard = ref<DashboardData | null>(null);
const radar = ref<RadarData | null>(null);
const weekly = ref<WeeklyReport | null>(null);

const subjectId = ref('');
const subjectOptions = computed(() => catalog.options('subjectId'));
const radarLoading = ref(false);
const radarError = ref('');

// 掌握度与推荐都按同一 subjectId 请求，各自维护加载与错误状态，互不拖累。
const masteryItems = ref<MasteryEstimate[] | null>(null);
const masteryLoading = ref(false);
const masteryError = ref('');
const masteryVersion = ref('');
const recommendationItems = ref<KnowledgeRecommendation[] | null>(null);
const recommendationLoading = ref(false);
const recommendationError = ref('');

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

function minutesText(minutes: number): number {
  return Math.round(minutes * 10) / 10;
}

function percent(value: number | null): string {
  return value === null || value === undefined ? '—' : `${Math.round(value * 100)}`;
}

function localTime(offsetMinutes: number): string {
  const d = new Date(Date.now() + offsetMinutes * 60000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

const trendOption = computed(() => {
  const curve = dashboard.value?.curve || [];
  return {
    color: ['#a57051'],
    tooltip: { trigger: 'axis' },
    grid: { left: 35, right: 15, top: 20, bottom: 25 },
    xAxis: {
      type: 'category',
      data: curve.map((p) => p.date.slice(5)),
      axisLine: { lineStyle: { color: '#E5E7EB' } },
      axisTick: { show: false },
      axisLabel: { color: '#80786b', fontSize: 10 },
    },
    yAxis: {
      type: 'value',
      name: '分钟',
      nameTextStyle: { color: '#80786b', fontSize: 10 },
      axisLabel: { color: '#80786b', fontSize: 10 },
      splitLine: { lineStyle: { color: '#F9FAFB', type: 'dashed' } },
    },
    series: [
      {
        type: 'line',
        smooth: true,
        symbolSize: 5,
        areaStyle: { color: '#f4eeeb' },
        data: curve.map((p) => minutesText(p.studyMinutes)),
      },
    ],
  };
});

// 薄弱点榜单只取最差的若干条：知识点动辄 50 个以上，逐条做雷达轴在固定高度里无法阅读。
const WEAK_RANK_LIMIT = 15;

const weakRankRows = computed(() => {
  const items = radar.value?.items || [];
  return items
    .map((item) => ({
      name: item.name,
      percent: item.mastery === null ? 0 : Math.round(item.mastery * 100),
    }))
    .sort((a, b) => a.percent - b.percent)
    .slice(0, WEAK_RANK_LIMIT)
    .reverse();
});

const radarOption = computed(() => {
  const rows = weakRankRows.value;
  return {
    grid: { left: 8, right: 46, top: 6, bottom: 6, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: {
      type: 'value',
      min: 0,
      max: 100,
      axisLabel: { color: '#9A9184', fontSize: 11, formatter: '{value}%' },
      axisLine: { show: false },
      axisTick: { show: false },
      splitLine: { lineStyle: { color: '#F3F4F6' } },
    },
    yAxis: {
      type: 'category',
      data: rows.map((row) => row.name),
      axisLabel: { color: '#5C5448', fontSize: 12, width: 88, overflow: 'truncate' },
      axisLine: { show: false },
      axisTick: { show: false },
    },
    series: [
      {
        type: 'bar',
        name: '掌握度',
        barWidth: 11,
        data: rows.map((row) => ({
          value: row.percent,
          itemStyle: {
            color: row.percent < 30 ? '#C4674E' : row.percent < 55 ? '#D58556' : '#A57051',
            borderRadius: [0, 6, 6, 0],
          },
        })),
        label: {
          show: true,
          position: 'right',
          distance: 6,
          color: '#80786B',
          fontSize: 11,
          formatter: '{c}%',
        },
      },
    ],
  };
});

// 容器高度跟条数走，避免固定高度把多条标签压在一起。
const radarChartHeight = computed(() => `${Math.max(200, weakRankRows.value.length * 24 + 44)}px`);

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
    error.value = e instanceof Error ? e.message : '学习数据读取失败';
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
  if (!subjectId.value) {
    radar.value = null;
    return;
  }
  radarLoading.value = true;
  radarError.value = '';
  try {
    const to = today();
    const data = (await execute('op073' as OperationId, {
      query: { subjectId: subjectId.value, from: minusDays(to, 29), to },
    })) as RadarData;
    radar.value = data;
  } catch (e) {
    radarError.value = e instanceof Error ? e.message : '薄弱点读取失败';
    radar.value = null;
  } finally {
    radarLoading.value = false;
  }
}

/** 读取知识点掌握度；模型未启用时后端返回规则口径，界面用徽标标出降级来源。 */
async function loadMastery(): Promise<void> {
  if (!subjectId.value) {
    masteryItems.value = null;
    masteryError.value = '';
    return;
  }
  masteryLoading.value = true;
  masteryError.value = '';
  try {
    const data = await execute('op139', { query: { subjectId: subjectId.value } });
    masteryItems.value = data.items;
    masteryVersion.value = data.algorithmVersion || '';
  } catch (e) {
    // 无网络或会话失效时进入明确错误态，交给 MasteryPanel 显示重试，不让页面崩掉。
    masteryError.value = e instanceof Error ? e.message : '掌握度读取失败';
    masteryItems.value = null;
  } finally {
    masteryLoading.value = false;
  }
}

/** 读取推荐练习；与掌握度分开加载，一个失败不影响另一个。 */
async function loadRecommendations(): Promise<void> {
  if (!subjectId.value) {
    recommendationItems.value = null;
    recommendationError.value = '';
    return;
  }
  recommendationLoading.value = true;
  recommendationError.value = '';
  try {
    const data = await execute('op140', { query: { subjectId: subjectId.value } });
    recommendationItems.value = data.items;
  } catch (e) {
    recommendationError.value = e instanceof Error ? e.message : '推荐练习读取失败';
    recommendationItems.value = null;
  } finally {
    recommendationLoading.value = false;
  }
}

/** 切换学科时三个分析面板一起刷新，保证掌握度、推荐与雷达口径一致。 */
function refreshAnalysis(): void {
  void loadRadar();
  void loadMastery();
  void loadRecommendations();
}

function setDays(value: number): void {
  if (days.value === value) return;
  days.value = value;
  void loadDashboard();
  void loadWeekly();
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
  // 契约规定 eventId 必须与 Idempotency-Key 完全一致，因此只生成一次。
  const eventId = crypto.randomUUID();
  try {
    const result = (await execute(
      'op071' as OperationId,
      {
        body: {
          eventId,
          type: form.value.type,
          startAt: start.toISOString(),
          endAt: end.toISOString(),
          taskId: null,
          focusSelfReport,
        },
      },
      { key: eventId },
    )) as { effectiveMinutes: number };
    savedMinutes.value = result.effectiveMinutes;
    app.notify(`已记录一次学习，计入 ${result.effectiveMinutes} 分钟`);
    void loadDashboard();
    void loadWeekly();
  } catch (e) {
    saveError.value = e instanceof Error ? e.message : '记录失败';
  } finally {
    saving.value = false;
  }
}

onMounted(async () => {
  form.value.startAt = localTime(-60);
  form.value.endAt = localTime(-30);
  subjectId.value = (subjectOptions.value[0]?.value as string) || '';
  if (!subjectId.value) {
    // 首次进入还没有加载过学科时，用数学知识树兜底并登记到学科下拉，
    // 否则掌握度与推荐会一直停在「还没有加载知识点」的空态。
    try {
      const id = await analytics.mathSubjectId(new Date().getFullYear() + 1);
      catalog.add('subjectId', id, '数学', { id, subjectId: id, name: '数学', discipline: 'math' });
      subjectId.value = id;
    } catch {
      // 兜底失败保持空态，由面板提示先去公共课学习加载学科。
    }
  }
  void loadDashboard();
  void loadWeekly();
  void loadRadar();
  if (subjectId.value) {
    void loadMastery();
    void loadRecommendations();
  }
});
</script>

<template>
  <section class="study-welcome">
    <div>
      <p class="welcome-kicker">研途 · 我的学习空间</p>
      <h2>把每一天，变成向前的积累。</h2>
      <p>{{ app.displayName }}，从今天的一项学习任务开始。</p>
      <RouterLink to="/planning" class="btn">查看学习计划</RouterLink>
    </div>
    <span class="welcome-symbol" aria-hidden="true"><AppIcon name="book" :size="38" /></span>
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
    <button class="text-btn small" type="button" :disabled="loading" @click="loadDashboard">
      刷新数据
    </button>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <p>累计学习时长</p>
      <b>{{ dashboard ? hours(dashboard.studyMinutes) : '—' }}<small>小时</small></b>
      <span>{{ dashboard?.from || '—' }} 至 {{ dashboard?.to || '—' }}</span>
    </div>
    <div class="dash-kpi-item">
      <p>练习正确率</p>
      <b>{{ percent(dashboard?.correctRate ?? null) }}<small>%</small></b>
      <span>累计 {{ dashboard?.attemptCount ?? '—' }} 次作答</span>
    </div>
    <div class="dash-kpi-item">
      <p>专注学习占比</p>
      <b>{{ percent(dashboard?.focus ?? null) }}<small>%</small></b>
      <span>来自学习记录里的专注自评</span>
    </div>
  </div>

  <div v-if="error" class="notice">
    {{ error }}
    <button class="text-btn small" type="button" @click="loadDashboard">重试</button>
  </div>

  <WorkspacePanels
    :tabs="[
      { id: 'overview', label: '学习概览' },
      { id: 'analysis', label: '知识掌握' },
      { id: 'report', label: '本周报告' },
      { id: 'record', label: '记录学习' },
    ]"
    ><template #overview
      ><section class="card dash-quick-row">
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
      <div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>学习时长曲线</h2>
            <span class="muted small">近 {{ days }} 天 · 按天聚合</span>
          </div>
          <div v-if="loading" class="dash-empty-compact">正在读取学习数据…</div>
          <template v-else-if="dashboard && dashboard.studyMinutes > 0">
            <ChartPanel
              :option="trendOption"
              :summary="`近${days}天共学习${minutesText(dashboard.studyMinutes)}分钟，曲线按天展示有效学习时长。`"
            />
          </template>
          <div v-else class="dash-empty">
            <span class="dash-empty-icon"><AppIcon name="clock" :size="22" /></span>
            <b>这段时间还没有学习记录</b>
            <p>在右侧「记录一次学习」里补一条，或先去做一组题，曲线就会长出来。</p>
            <RouterLink to="/practice" class="btn dash-empty-cta"
              >去刷几道题<AppIcon name="arrow" :size="15"
            /></RouterLink>
          </div>
        </section></div
    ></template>
    <template #analysis
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>薄弱知识点排行</h2>
            <span class="muted small">按知识追踪模型估算的掌握度从低到高排</span>
          </div>
          <div class="dl-field">
            <label for="radar-subject">学科</label>
            <select
              id="radar-subject"
              v-model="subjectId"
              class="dl-input"
              @change="refreshAnalysis"
            >
              <option value="">请选择学科</option>
              <option v-for="item in subjectOptions" :key="String(item.value)" :value="item.value">
                {{ item.text }}
              </option>
            </select>
          </div>
          <div v-if="radarLoading" class="dash-empty-compact">正在读取薄弱点…</div>
          <div v-else-if="radarError" class="notice">{{ radarError }}</div>
          <template v-else-if="radar && radar.items.length">
            <ChartPanel
              :option="radarOption"
              :chart-height="radarChartHeight"
              :summary="`共${radar.items.length}个知识点，按掌握度从低到高展示最薄弱的${weakRankRows.length}个，样本不足的知识点按0处理。`"
            />
          </template>
          <div v-else class="dash-empty">
            <span class="dash-empty-icon"><AppIcon name="target" :size="22" /></span>
            <b>{{ subjectId ? '这个学科还没有作答样本' : '还没有可选学科' }}</b>
            <p>
              {{
                subjectId
                  ? '做几道这个学科的题，掌握度才会被计算。'
                  : '先在「公共课学习」或「学习计划」里加载学科后回到这里。'
              }}
            </p>
            <RouterLink to="/practice" class="btn secondary dash-empty-cta-sm">去练习</RouterLink>
          </div>
        </section>

        <MasteryPanel
          :items="masteryItems"
          :loading="masteryLoading"
          :error="masteryError"
          :algorithm-version="masteryVersion"
          @retry="loadMastery"
        />

        <RecommendationList
          :items="recommendationItems"
          :loading="recommendationLoading"
          :error="recommendationError"
          :subject-id="subjectId"
          @retry="loadRecommendations"
        /></div
    ></template>
    <template #report
      ><div class="panel-content">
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
            报告由后台按周自动汇总；本周数据尚未生成时会显示“待生成”，生成后会自动更新。
          </p>
        </section>
      </div></template
    >
    <template #record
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
            本页所有数字来自学习数据仪表盘接口，按中国标准时间聚合；没有样本的指标显示「—」，不做估算。
          </p>
          <p class="muted small">
            统计口径：{{ modelVersionLabel(dashboard?.algorithmVersion) }}
          </p>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>
