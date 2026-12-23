<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useAppStore } from '../stores/app';
import { useCatalogStore } from '../stores/catalog';
import { execute, subscribeEvents, type OperationId } from '../api/contract';
import { analytics } from '../api/analytics';
import { localDate } from '../domain/logic';
import { modelVersionLabel } from '../domain/mastery';
import { track, usePageDwell } from '../composables/useBehaviorTracker';
import { HEARTBEAT_TIMEOUT_MS, heartbeatExpired, liveStatusText, type LiveState } from '../realtime/live-health';
import ChartPanel from '../components/ChartPanel.vue';
import AppIcon from '../components/AppIcon.vue';
import MasteryPanel from '../components/MasteryPanel.vue';
import RealtimeRecommendationPanel from '../components/RealtimeRecommendationPanel.vue';
import type { MasteryEstimate } from '../api/generated';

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
const PUBLIC_SUBJECT_IDS = [
  '30000000-0000-4000-8000-000000000001',
  '30000000-0000-4000-8000-000000000002',
  '30000000-0000-4000-8000-000000000003',
];
const PUBLIC_SUBJECT_ID_SET = new Set(PUBLIC_SUBJECT_IDS);

interface SubjectOption {
  value: string;
  text: string;
  group: 'public' | 'professional';
}

// 学科列表来自 op149；若之前练习页已登记过学科，按记录里的分组字段归类并统一排序。
const subjectOptions = computed<SubjectOption[]>(() =>
  catalog
    .options('subjectId')
    .map((item) => {
      const recordGroup = item.record?.group;
      const group: SubjectOption['group'] =
        recordGroup === 'professional'
          ? 'professional'
          : recordGroup === 'public' || PUBLIC_SUBJECT_ID_SET.has(String(item.value))
            ? 'public'
            : 'professional';
      return { value: String(item.value), text: item.text, group };
    })
    .sort((a, b) => {
      if (a.group !== b.group) return a.group === 'public' ? -1 : 1;
      if (a.group === 'public')
        return PUBLIC_SUBJECT_IDS.indexOf(a.value) - PUBLIC_SUBJECT_IDS.indexOf(b.value);
      return a.text.localeCompare(b.text, 'zh-CN');
    }),
);
const publicSubjectOptions = computed(() => subjectOptions.value.filter((item) => item.group === 'public'));
const professionalSubjectOptions = computed(() =>
  subjectOptions.value.filter((item) => item.group === 'professional'),
);
const radarLoading = ref(false);
const radarError = ref('');

// 掌握度与推荐都按同一 subjectId 请求，各自维护加载与错误状态，互不拖累。
const masteryItems = ref<MasteryEstimate[] | null>(null);
const masteryLoading = ref(false);
const masteryError = ref('');
const masteryVersion = ref('');
const refreshTick = ref(0);

// 大屏模式与实时连接状态：投屏时使用浏览器全屏，断流或假连接时给出明确提示并定时兜底刷新。
usePageDwell('dashboard');
track('page_view', { entry: 'dashboard' });
const screenRoot = ref<HTMLElement | null>(null);
const screenMode = ref(false);
const liveState = ref<LiveState>('idle');
const liveStale = ref(false);
const lastRefreshAt = ref('');
let closeEvents: (() => void) | undefined;
let lastBeatAt = 0;
let watchdogTimer: ReturnType<typeof setInterval> | undefined;
let pollTimer: ReturnType<typeof setInterval> | undefined;
const liveText = computed(() => liveStatusText(liveState.value, liveStale.value));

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

interface WeakRankRow {
  knowledgeId: string;
  name: string;
  percent: number | null;
  attempted: boolean;
}

const weakRankRows = computed<WeakRankRow[]>(() => {
  const seen = new Set<string>();
  const rows: WeakRankRow[] = [];
  for (const item of radar.value?.items || []) {
    if (seen.has(item.knowledgeId)) continue;
    seen.add(item.knowledgeId);
    const attempted = item.mastery !== null && item.mastery !== undefined;
    rows.push({
      knowledgeId: item.knowledgeId,
      name: item.name,
      percent: attempted ? Math.round((item.mastery as number) * 100) : null,
      attempted,
    });
  }
  // 有作答的按掌握度从低到高排在前面；未作答的不按 0% 参与排行，统一放最后并标为“未作答”。
  return rows.sort((a, b) => {
    if (a.attempted !== b.attempted) return a.attempted ? -1 : 1;
    if (a.attempted && b.attempted) return (a.percent ?? 0) - (b.percent ?? 0);
    return 0;
  });
});

const weakRankAttempted = computed(() => weakRankRows.value.filter((row) => row.attempted).length);

const radarOption = computed(() => {
  const rows = weakRankRows.value;
  return {
    grid: { left: 8, right: 58, top: 6, bottom: 6, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: any) => {
        const p = Array.isArray(params) ? params[0] : params;
        const value = p?.data?.attempted ? `${p.data.value}%` : '未作答';
        return `${p?.name ?? ''}<br/>掌握度：${value}`;
      },
    },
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
        data: rows.map((row) =>
          row.attempted
            ? {
                value: row.percent,
                attempted: true,
                itemStyle: {
                  color:
                    (row.percent ?? 0) < 30
                      ? '#C4674E'
                      : (row.percent ?? 0) < 55
                        ? '#D58556'
                        : '#A57051',
                  borderRadius: [0, 6, 6, 0],
                },
              }
            : {
                value: 0,
                attempted: false,
                itemStyle: { color: 'transparent' },
                label: {
                  show: true,
                  position: 'right',
                  distance: 6,
                  color: '#9A9184',
                  fontSize: 11,
                  formatter: '未作答',
                },
              },
        ),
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

// 容器高度跟条数走；超过最大高度时由外层滚动容器出现纵向滚动条。
const radarChartHeight = computed(() => `${Math.max(200, weakRankRows.value.length * 24 + 44)}px`);

const radarSummary = computed(() => {
  const total = weakRankRows.value.length;
  const attempted = weakRankAttempted.value;
  return `共${total}个可练习知识点，其中已作答${attempted}个；有作答的按掌握度从低到高排在前面，未作答的排在末尾并标为“未作答”。`;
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

/** 刷新看板全部面板；实时重连或断流兜底轮询时也会调用。 */
function refreshAll(): void {
  void loadDashboard();
  void loadWeekly();
  if (subjectId.value) refreshAnalysis();
  refreshTick.value += 1;
  lastRefreshAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false });
}

function onHeartbeat(): void {
  lastBeatAt = Date.now();
  liveStale.value = false;
  if (liveState.value !== 'online') {
    liveState.value = 'online';
    refreshAll();
  }
}

/** 建立 SSE 事件流，监听服务端 15 秒命名心跳；EventSource 自身负责断线重连。 */
function startLiveConnection(): void {
  closeEvents = subscribeEvents(
    () => onHeartbeat(),
    () => refreshAll(),
    {
      onState: (state) => {
        liveState.value = state;
        if (state === 'online') {
          if (!lastBeatAt) lastBeatAt = Date.now();
          liveStale.value = false;
        } else {
          liveStale.value = true;
        }
      },
      onHeartbeat: () => onHeartbeat(),
    },
  );
  watchdogTimer = setInterval(() => {
    // 页面在后台时浏览器会节流定时器，不据此判定断流。
    if (document.hidden) return;
    if (liveState.value === 'online' && heartbeatExpired(lastBeatAt, Date.now(), HEARTBEAT_TIMEOUT_MS)) {
      liveState.value = 'reconnecting';
      liveStale.value = true;
      refreshAll();
    }
  }, 5000);
  // 非在线状态（断流/假连接）每分钟兜底刷新一次，保证页面数字不会长期定格。
  pollTimer = setInterval(() => {
    if (!document.hidden && liveState.value !== 'online') refreshAll();
  }, 60000);
}

function toggleScreenMode(): void {
  if (screenMode.value) {
    screenMode.value = false;
    if (document.fullscreenElement) void document.exitFullscreen?.();
    return;
  }
  screenMode.value = true;
  if (screenRoot.value?.requestFullscreen && !document.fullscreenElement) {
    void screenRoot.value.requestFullscreen().catch(() => {
      /* 浏览器不允许全屏时退回页面内固定铺满样式。 */
    });
  }
}

function onFullscreenChange(): void {
  // 用户按 Esc 退出浏览器全屏时同步关闭大屏样式。
  if (!document.fullscreenElement && screenMode.value) screenMode.value = false;
}

/** 切换学科时三个分析面板一起刷新，保证掌握度、推荐与雷达口径一致。 */
function refreshAnalysis(): void {
  void loadRadar();
  void loadMastery();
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

/** 加载全部可分析学科；接口异常时退回数学一，保证面板仍有默认学科可用。 */
async function loadSubjects(): Promise<void> {
  try {
    const data = await execute('op149', {});
    for (const item of data.items) {
      catalog.add('subjectId', item.subjectId, item.name, {
        id: item.subjectId,
        subjectId: item.subjectId,
        name: item.name,
        group: item.group,
        leafCount: item.leafCount,
      });
    }
  } catch {
    try {
      const id = await analytics.mathSubjectId(new Date().getFullYear() + 1);
      catalog.add('subjectId', id, '数学一', {
        id,
        subjectId: id,
        name: '数学一',
        group: 'public',
        discipline: 'math',
      });
    } catch {
      // 兜底失败保持空态，由面板提示稍后重试。
    }
  }
  const currentValid = subjectOptions.value.some((item) => item.value === subjectId.value);
  if (!currentValid)
    subjectId.value =
      subjectOptions.value.find((item) => item.value === '30000000-0000-4000-8000-000000000001')
        ?.value ||
      subjectOptions.value[0]?.value ||
      '';
}

onMounted(async () => {
  form.value.startAt = localTime(-60);
  form.value.endAt = localTime(-30);
  await loadSubjects();
  void loadDashboard();
  void loadWeekly();
  void loadRadar();
  if (subjectId.value) void loadMastery();
  lastRefreshAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false });
  document.addEventListener('fullscreenchange', onFullscreenChange);
  startLiveConnection();
});

onBeforeUnmount(() => {
  closeEvents?.();
  if (watchdogTimer) clearInterval(watchdogTimer);
  if (pollTimer) clearInterval(pollTimer);
  document.removeEventListener('fullscreenchange', onFullscreenChange);
  if (document.fullscreenElement && screenMode.value) void document.exitFullscreen?.();
});
</script>

<template>
  <div ref="screenRoot" class="dashboard-screen" :class="{ 'screen-mode': screenMode }">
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
    <button class="text-btn small" type="button" :disabled="loading" @click="refreshAll">
      刷新数据
    </button>
    <button class="text-btn small" type="button" @click="toggleScreenMode">
      {{ screenMode ? '退出大屏' : '大屏模式' }}
    </button>
  </div>

  <div class="live-bar" role="status" aria-live="polite">
    <span class="live-dot" :class="liveState"></span>
    <span>{{ liveText }}</span>
    <span v-if="lastRefreshAt" class="muted small">最近刷新 {{ lastRefreshAt }}</span>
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
              <optgroup v-if="publicSubjectOptions.length" label="公共课">
                <option v-for="item in publicSubjectOptions" :key="item.value" :value="item.value">
                  {{ item.text }}
                </option>
              </optgroup>
              <optgroup v-if="professionalSubjectOptions.length" label="专业课">
                <option
                  v-for="item in professionalSubjectOptions"
                  :key="item.value"
                  :value="item.value"
                >
                  {{ item.text }}
                </option>
              </optgroup>
            </select>
          </div>
          <div v-if="radarLoading" class="dash-empty-compact">正在读取薄弱点…</div>
          <div v-else-if="radarError" class="notice">{{ radarError }}</div>
          <template v-else-if="radar && radar.items.length">
            <div class="radar-scroll">
              <ChartPanel :option="radarOption" :chart-height="radarChartHeight" :summary="radarSummary" />
            </div>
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

        <RealtimeRecommendationPanel :subject-id="subjectId" :refresh-key="refreshTick" /></div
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
  </div>
</template>

<style scoped>
/* 知识点行数较多时限制图表区域高度，出现纵向滚动条，避免把页面无限拉长。 */
.radar-scroll {
  max-height: 460px;
  overflow-y: auto;
  padding-right: 4px;
}

/* 实时连接状态条：在线/重连/被代理拦截三种状态用不同颜色区分，避免断流时页面静默定格。 */
.live-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 0 4px;
  font-size: 12px;
  color: #80786b;
}
.live-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #c9c2b8;
}
.live-dot.online {
  background: #4f9d69;
}
.live-dot.reconnecting {
  background: #d58556;
}
.live-dot.blocked {
  background: #c4674e;
}

/* 大屏/投屏模式：全屏或页面内固定铺满，内容居中并放宽间距，避免投屏分辨率下卡片挤压错乱。 */
.dashboard-screen:fullscreen,
.dashboard-screen.screen-mode {
  background: #fbf9f6;
  overflow-y: auto;
  padding: 24px 32px 40px;
  box-sizing: border-box;
}
.dashboard-screen:fullscreen > *,
.dashboard-screen.screen-mode > * {
  max-width: 1680px;
  margin-left: auto;
  margin-right: auto;
}
.dashboard-screen.screen-mode {
  position: fixed;
  inset: 0;
  z-index: 120;
}
@media (min-width: 1500px) {
  .dashboard-screen:fullscreen .dash-kpi,
  .dashboard-screen.screen-mode .dash-kpi {
    gap: 20px;
  }
  .dashboard-screen:fullscreen .dash-kpi-item b,
  .dashboard-screen.screen-mode .dash-kpi-item b {
    font-size: 30px;
  }
}
</style>
