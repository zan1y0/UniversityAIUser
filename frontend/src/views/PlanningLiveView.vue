<script setup lang="ts">
// 【答辩】学习计划页面：generate() 调 op050 生成候选计划，confirmPlan() 调 op053 确认，complete()/adjust() 调 op055/op054。
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useCatalogStore } from '../stores/catalog';
import { localDate } from '../domain/logic';
import type { Plan, PlanInput, PlanProgress, PlanTask } from '../api/generated';

const catalog = useCatalogStore();
const route = useRoute();
const router = useRouter();

const targetDate = ref(localDate(new Date(Date.now() + 60 * 86400000)));
const dailyMinutes = ref(120);
const planId = ref('');
const plan = ref<Plan | null>(null);
const progress = ref<PlanProgress | null>(null);
const view = ref<'day' | 'week' | 'month'>('day');
const browseDate = ref(localDate());
const todayText = ref(localDate());
const busy = ref(false);
const formOpen = ref(false);
const panel = ref('main');
const jobText = ref('');
const errorText = ref('');
const adjustReason = ref('进度落后，需要压缩每日任务');
const adjustBudget = ref(90);
const adjustMessage = ref('');
const adjustError = ref('');
const adjustProgress = ref('');
const studyDays = ref<number[]>([1, 2, 3, 4, 5, 6, 7]);
const subjectWeights = ref<Record<string, number>>({});
const rescheduleId = ref('');
const rescheduleDate = ref('');

const weekdayOptions = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 7, label: '周日' },
];
const weekdayNames = ['', '周一', '周二', '周三', '周四', '周五', '周六', '周日'];

const taskStatusText: Record<string, string> = {
  pending: '待完成',
  completed: '已完成',
  overdue: '已超期',
};

const totalMinutes = computed(() => plan.value?.tasks.reduce((n, t) => n + t.minutes, 0) ?? 0);
const rate = computed(() => progress.value?.completionRate ?? null);
const formSubjects = computed(() => plan.value?.subjects ?? []);
function formatWeight(weight: number): string {
  if (!Number.isFinite(weight)) return '1';
  return String(Number(weight.toFixed(2)));
}
const draftSummary = computed(() => {
  const p = plan.value;
  if (!p || p.status !== 'draft') return '';
  const parts: string[] = [];
  if (p.subjects?.length)
    parts.push('学科：' + p.subjects.map((s) => `${s.name} ×${formatWeight(s.weight)}`).join('、'));
  parts.push(`每天 ${p.dailyMinutes} 分钟`);
  if (p.studyDays?.length)
    parts.push(
      '学习日：' +
        (p.studyDays.length === 7 ? '每天' : p.studyDays.map((d) => weekdayNames[d]).join('、')),
    );
  const dates = p.tasks.map((t) => t.scheduledDate).sort();
  if (dates.length)
    parts.push(
      `已排 ${dates[0]} 至 ${dates[dates.length - 1]}，共 ${p.tasks.length} 条 · ${p.tasks.reduce((n, t) => n + t.minutes, 0)} 分钟`,
    );
  parts.push(`目标考试日期 ${p.targetDate}`);
  const retained = p.tasks.filter((t) => t.status === 'completed').length;
  if (retained) parts.push(`沿用已完成任务 ${retained} 条`);
  return parts.join(' · ');
});

function uid(): string {
  return crypto.randomUUID();
}

function planIdFromResult(result: unknown): string {
  if (!result || typeof result !== 'object') return '';
  const record = result as Record<string, unknown>;
  const direct = record.planId;
  if (typeof direct === 'string') return direct;
  const inner = record.plan;
  if (
    inner &&
    typeof inner === 'object' &&
    typeof (inner as Record<string, unknown>).id === 'string'
  )
    return String((inner as Record<string, unknown>).id);
  if (typeof record.id === 'string') return record.id;
  return '';
}

const jobStatusText: Record<string, string> = {
  queued: '排队中',
  running: '生成中',
  completed: '已完成',
  failed: '生成失败',
  failed_retryable: '可重试的失败',
  cancelled: '已取消',
};

async function waitJob(jobId: string, onProgress?: (text: string) => void): Promise<unknown> {
  for (let i = 0; i < 180; i += 1) {
    const job = await execute('op009', { path: { id: jobId } });
    const text = `计划生成${jobStatusText[job.status] || job.status} · ${job.progress}%`;
    jobText.value = text;
    onProgress?.(text);
    if (job.status === 'completed') return job.result;
    if (['failed', 'failed_retryable', 'cancelled'].includes(job.status))
      throw new Error(job.error?.message || '计划生成失败');
    await new Promise((resolve) => setTimeout(resolve, 1500));
  }
  return null;
}

function openForm() {
  errorText.value = '';
  jobText.value = '';
  const weights: Record<string, number> = {};
  for (const s of plan.value?.subjects ?? [])
    weights[s.subjectId] = Number.isFinite(s.weight) ? Number(s.weight.toFixed(2)) : 1;
  subjectWeights.value = weights;
  studyDays.value = plan.value?.studyDays?.length
    ? [...plan.value.studyDays]
    : [1, 2, 3, 4, 5, 6, 7];
  formOpen.value = true;
}

function closeForm() {
  errorText.value = '';
  formOpen.value = false;
}

function toggleStudyDay(day: number) {
  if (studyDays.value.includes(day)) {
    if (studyDays.value.length <= 1) return;
    studyDays.value = studyDays.value.filter((d) => d !== day);
  } else {
    studyDays.value = [...studyDays.value, day].sort((a, b) => a - b);
  }
}

async function generate() {
  busy.value = true;
  errorText.value = '';
  adjustMessage.value = '';
  jobText.value = '正在创建计划生成任务…';
  try {
    const profile = (await catalog.loadProfile()) ?? catalog.profile;
    const body: PlanInput = {
      profileVersion: profile?.version ?? 1,
      targetDate: targetDate.value,
      dailyMinutes: Number(dailyMinutes.value),
      baseline: [],
      studyDays: [...studyDays.value].sort((a, b) => a - b),
    };
    const weights = Object.entries(subjectWeights.value)
      .map(([subjectId, weight]) => ({
        subjectId,
        weight: Math.min(10, Math.max(0.1, Number(weight) || 1)),
      }))
      .filter((w) => Number.isFinite(w.weight));
    if (weights.length) body.subjectWeights = weights;
    const accepted = await execute('op050', { body }, { key: uid() });
    const result = await waitJob(accepted.jobId);
    if (!result) {
      jobText.value = '任务仍在生成，稍后可在下方查看';
      return;
    }
    const id = planIdFromResult(result);
    if (!id) throw new Error('任务已完成，但没有返回计划编号');
    planId.value = id;
    formOpen.value = false;
    todayText.value = localDate();
    browseDate.value = todayText.value;
    await loadPlan();
  } catch (error) {
    errorText.value =
      error instanceof ApiError ? error.message : String((error as Error)?.message ?? error);
  } finally {
    busy.value = false;
  }
}

async function loadPlan() {
  if (!planId.value) return;
  errorText.value = '';
  rescheduleId.value = '';
  try {
    plan.value = await execute('op051', {
      path: { id: planId.value },
      query: { view: view.value, date: browseDate.value || todayText.value },
    });
    progress.value = await execute('op056', {
      path: { id: planId.value },
      query: { timeRange: 'week' },
    });
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '计划读取失败，请稍后重试';
  }
}

async function goToday() {
  todayText.value = localDate();
  browseDate.value = todayText.value;
  await loadPlan();
}

async function setView(next: 'day' | 'week' | 'month') {
  view.value = next;
  await loadPlan();
}

function startReschedule(task: PlanTask) {
  errorText.value = '';
  rescheduleId.value = task.id;
  rescheduleDate.value = task.scheduledDate;
}

async function applyReschedule(task: PlanTask) {
  if (!plan.value || !rescheduleDate.value) return;
  try {
    await execute('op052', {
      path: { id: plan.value.id, taskId: task.id },
      body: { version: task.version, scheduledDate: rescheduleDate.value },
    });
    jobText.value = `已将「${task.content || '学习任务'}」改期到 ${rescheduleDate.value}`;
    await loadPlan();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '改期失败，请稍后重试';
  }
}

async function complete(task: PlanTask) {
  if (!plan.value) return;
  // 契约规定 eventId 必须与 Idempotency-Key 完全一致，因此只生成一次。
  const eventId = uid();
  try {
    const updated = await execute(
      'op055',
      {
        path: { id: plan.value.id, taskId: task.id },
        body: { version: task.version, eventId },
      },
      { key: eventId },
    );
    plan.value = {
      ...plan.value,
      tasks: plan.value.tasks.map((t) => (t.id === task.id ? updated : t)),
    };
    progress.value = await execute('op056', {
      path: { id: plan.value.id },
      query: { timeRange: 'week' },
    });
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '标记完成失败，请稍后重试';
  }
}

async function confirmPlan() {
  if (!plan.value) return;
  try {
    await execute(
      'op053',
      { path: { id: plan.value.id }, body: { version: plan.value.version } },
      { key: uid() },
    );
    await loadPlan();
    await catalog.loadProfile();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '确认计划失败，请稍后重试';
  }
}

async function adjust() {
  if (!plan.value || plan.value.status !== 'active') return;
  busy.value = true;
  errorText.value = '';
  adjustError.value = '';
  adjustMessage.value = '';
  adjustProgress.value = '';
  const previousTarget = plan.value.targetDate;
  try {
    const reason = adjustReason.value.trim();
    if (!reason) throw new Error('请填写调整原因');
    const timeBudget = Number(adjustBudget.value);
    if (!Number.isFinite(timeBudget) || timeBudget < 30 || timeBudget > 600) {
      throw new Error('每日学习时长请在 30 到 600 分钟之间');
    }
    const accepted = await execute(
      'op054',
      {
        path: { id: plan.value.id },
        body: {
          reason,
          timeBudget,
          progressVersion: progress.value?.version ?? plan.value.version,
        },
      },
      { key: uid() },
    );
    adjustProgress.value = '正在生成调整草稿…';
    const result = await waitJob(accepted.jobId, (text) => {
      adjustProgress.value = text;
    });
    if (!result) {
      adjustProgress.value = '调整任务仍在生成，请稍后点击“刷新”查看';
      return;
    }
    const id = planIdFromResult(result);
    if (!id) throw new Error('调整完成，但没有返回新的计划编号');
    planId.value = id;
    todayText.value = localDate();
    browseDate.value = todayText.value;
    await router.replace({ query: { ...route.query, planId: id } });
    await loadPlan();
    panel.value = 'main';
    if (plan.value?.targetDate && plan.value.targetDate !== previousTarget) {
      adjustMessage.value = `原目标日期已过期，新草稿的目标日期已顺延至 ${plan.value.targetDate}，请在“计划与任务”中确认后生效。`;
    } else if ((plan.value?.status as string | undefined) === 'draft') {
      adjustMessage.value = '已生成调整后的候选计划，请在“计划与任务”中确认后生效。';
    } else {
      adjustMessage.value = '计划已按进度调整。';
    }
  } catch (error) {
    adjustError.value =
      error instanceof ApiError ? error.message : String((error as Error)?.message ?? error);
  } finally {
    busy.value = false;
  }
}

onMounted(async () => {
  const fromQuery = route.query.planId;
  if (typeof fromQuery === 'string' && fromQuery) planId.value = fromQuery;
  if (!planId.value) {
    const profile = catalog.profile ?? (await catalog.loadProfile());
    const active = profile?.activePlanId;
    if (typeof active === 'string' && active) planId.value = active;
  }
  if (planId.value) void loadPlan();
});
</script>

<template>
  <WorkspacePanels
    v-model="panel"
    :tabs="[
      { id: 'main', label: '计划与任务' },
      { id: 'secondary', label: '进度与调整' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>{{ plan && !formOpen ? '计划任务' : '生成候选计划' }}</h2>
            <span class="muted small">{{ jobText }}</span>
          </div>

          <div v-if="!plan || formOpen" class="dash-toolbar">
            <label class="field">
              <span>目标考试日期</span>
              <input v-model="targetDate" type="date" />
            </label>
            <label class="field field-narrow">
              <span>每日学习分钟</span>
              <input v-model.number="dailyMinutes" type="number" min="30" max="600" step="10" />
            </label>
            <button class="btn" :disabled="busy" @click="generate">
              {{ busy ? '生成中…' : '生成候选计划' }}
            </button>
            <button v-if="formOpen" class="btn secondary" :disabled="busy" @click="closeForm">
              返回当前计划
            </button>
          </div>
          <div v-else class="dash-toolbar">
            <label class="field">
              <span>视图</span>
              <select
                :value="view"
                @change="
                  setView(($event.target as HTMLSelectElement).value as 'day' | 'week' | 'month')
                "
              >
                <option value="day">按天</option>
                <option value="week">按周</option>
                <option value="month">按月</option>
              </select>
            </label>
            <label class="field field-narrow">
              <span>查看日期</span>
              <input v-model="browseDate" type="date" @change="loadPlan" />
            </label>
            <button v-if="browseDate !== todayText" class="btn secondary" @click="goToday">
              回到今天
            </button>
            <button
              class="btn secondary"
              :disabled="!plan"
              @click="confirmPlan"
              v-if="plan.status === 'draft'"
            >
              确认这份计划
            </button>
            <button class="btn secondary" :disabled="busy" @click="openForm">重新选择条件</button>
            <button class="btn secondary" @click="loadPlan">刷新</button>
          </div>

          <div v-if="!plan || formOpen" class="dash-options">
            <div class="option-group">
              <span class="option-label">每周学习日</span>
              <div class="option-row">
                <label v-for="d in weekdayOptions" :key="d.value" class="check-item">
                  <input
                    type="checkbox"
                    :checked="studyDays.includes(d.value)"
                    @change="toggleStudyDay(d.value)"
                  />
                  <span>{{ d.label }}</span>
                </label>
              </div>
            </div>
            <div v-if="formSubjects.length" class="option-group">
              <span class="option-label">学科时间权重（越大分到的时间越多，1 为标准）</span>
              <div class="option-row">
                <label v-for="s in formSubjects" :key="s.subjectId" class="weight-item">
                  <span>{{ s.name }}</span>
                  <input
                    v-model.number="subjectWeights[s.subjectId]"
                    type="number"
                    min="0.1"
                    max="10"
                    step="0.1"
                  />
                </label>
              </div>
            </div>
            <p v-else-if="!plan" class="muted small">首次生成后，可在这里按学科调整时间权重。</p>
          </div>

          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          <p v-if="adjustMessage" class="dash-success">{{ adjustMessage }}</p>
          <p v-if="plan && plan.status === 'draft' && !formOpen" class="dash-notice">
            这是尚未生效的候选计划。点击「确认这份计划」后才会替换当前生效计划。
          </p>
          <p v-else class="dash-notice">
            {{
              formOpen && plan
                ? '重新生成只会创建新的候选计划，不会覆盖当前生效计划；确认后才会替换。'
                : '计划每次只排未来 7 天，未完成的任务会自动顺延；候选计划确认后生效，任务完成情况会自动保存。'
            }}
          </p>
          <p v-if="plan && plan.status === 'draft' && !formOpen && draftSummary" class="dash-summary">
            {{ draftSummary }}
          </p>
        </section>

        <section v-if="plan && !formOpen" class="card">
          <div class="card-heading">
            <h2>任务清单</h2>
            <span class="muted small"
              >{{ plan.tasks.length }} 项 · 合计 {{ totalMinutes }} 分钟</span
            >
          </div>
          <div v-if="!plan.tasks.length" class="dash-empty">
            <h3>这个视图还没有任务</h3>
            <p>换一个视图，或调整查看日期后刷新。</p>
          </div>
          <div v-else class="dash-list">
            <div v-for="task in plan.tasks" :key="task.id" class="dash-row">
              <div class="dash-row-main">
                <div class="dash-row-title">
                  {{ task.content || '学习任务' }}
                  <span class="tag">{{ taskStatusText[task.status] || task.status }}</span>
                </div>
                <div class="dash-row-meta">{{ task.scheduledDate }} · {{ task.minutes }} 分钟</div>
                <div v-if="rescheduleId === task.id" class="reschedule-row">
                  <input
                    v-model="rescheduleDate"
                    type="date"
                    :min="todayText"
                    :max="plan.targetDate"
                  />
                  <button class="btn secondary dash-row-btn" @click="applyReschedule(task)">
                    确定改期
                  </button>
                  <button class="btn secondary dash-row-btn" @click="rescheduleId = ''">
                    取消
                  </button>
                </div>
              </div>
              <div class="dash-row-actions">
                <button
                  v-if="task.status !== 'completed'"
                  class="btn secondary dash-row-btn"
                  @click="startReschedule(task)"
                >
                  改期
                </button>
                <button
                  v-if="task.status !== 'completed'"
                  class="btn secondary dash-row-btn"
                  @click="complete(task)"
                >
                  标记完成
                </button>
                <span v-else class="muted small">已完成</span>
              </div>
            </div>
          </div>
        </section>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>计划进度</h2></div>
          <ul class="rail-stats">
            <li>
              <span>本周计划</span><b>{{ progress ? `${progress.plannedMinutes} 分` : '—' }}</b>
            </li>
            <li>
              <span>已完成</span><b>{{ progress ? `${progress.completedMinutes} 分` : '—' }}</b>
            </li>
            <li>
              <span>任务数</span
              ><b>{{ progress ? `${progress.completedTasks}/${progress.plannedTasks}` : '—' }}</b>
            </li>
            <li>
              <span>完成率</span
              ><b>{{ rate === null ? '—' : Math.round((rate ?? 0) * 100) + '%' }}</b>
            </li>
          </ul>
          <div class="rail-bar">
            <i :style="{ width: `${Math.round((rate ?? 0) * 100)}%` }"></i>
          </div>
          <p class="muted small">按时完成比一次做很多更重要。</p>
        </section>

        <section v-if="plan" class="card rail-card">
          <div class="card-heading"><h2>调整计划</h2></div>
          <p v-if="plan.status !== 'active'" class="dash-notice">
            当前为候选计划（草稿），确认生效后才能按进度调整。
          </p>
          <label class="field">
            <span>调整原因</span>
            <input v-model="adjustReason" placeholder="例如：进度落后" />
          </label>
          <label class="field">
            <span>新的每日分钟</span>
            <input
              v-model.number="adjustBudget"
              type="number"
              min="30"
              max="600"
              step="10"
              :disabled="plan.status !== 'active'"
            />
          </label>
          <button
            class="btn secondary block"
            :disabled="busy || plan.status !== 'active'"
            @click="adjust"
          >
            {{ busy ? '调整中…' : '按进度调整' }}
          </button>
          <p v-if="adjustProgress" class="dash-notice">{{ adjustProgress }}</p>
          <p v-if="adjustError" class="dash-error">{{ adjustError }}</p>
          <p v-if="adjustMessage" class="dash-success">{{ adjustMessage }}</p>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>计划提醒</h2></div>
          <ul class="rail-notes">
            <li>计划每次只排未来 7 天，打开页面时会自动补齐新的一天。</li>
            <li>昨天没完成的任务会自动顺延到今天，也可以手动改期。</li>
            <li>候选计划确认后才进入执行状态，完成情况进入学习数据页统计。</li>
          </ul>
          <RouterLink to="/dashboard" class="btn secondary block">去看学习数据</RouterLink>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.block {
  width: 100%;
  margin-top: 10px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.dash-success {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #166534;
}
.field-narrow {
  flex: 0 0 150px;
}
.dash-toolbar {
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
}
.dash-options {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 14px;
}
.option-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.option-label {
  font-size: 11.5px;
  color: var(--c-text-2);
}
.option-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  align-items: center;
}
.check-item,
.weight-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: var(--c-text-3);
}
.weight-item input {
  width: 64px;
  border: 1px solid var(--c-line);
  background: #ffffff;
  padding: 5px 7px;
  border-radius: 8px;
  font-size: 12px;
  color: var(--c-text-3);
}
.dash-summary {
  margin: 6px 0 0;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--c-muted);
}
.dash-list .dash-row {
  grid-template-columns: minmax(0, 1fr) auto;
}
.dash-row-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}
.reschedule-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}
.reschedule-row input {
  border: 1px solid var(--c-line);
  background: #ffffff;
  padding: 6px 8px;
  border-radius: 8px;
  font-size: 12px;
  color: var(--c-text-3);
}
</style>