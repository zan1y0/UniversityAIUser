<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useCatalogStore } from '../stores/catalog';
import { localDate } from '../domain/logic';
import type { Plan, PlanProgress, PlanTask } from '../api/generated';

const catalog = useCatalogStore();
const route = useRoute();
const router = useRouter();

const targetDate = ref(localDate(new Date(Date.now() + 60 * 86400000)));
const dailyMinutes = ref(120);
const planId = ref('');
const plan = ref<Plan | null>(null);
const progress = ref<PlanProgress | null>(null);
const view = ref<'day' | 'week' | 'month'>('day');
const busy = ref(false);
const jobText = ref('');
const errorText = ref('');
const adjustReason = ref('进度落后，需要压缩每日任务');
const adjustBudget = ref(90);
const panel = ref('main');
const adjustMessage = ref('');
const adjustError = ref('');
const adjustProgress = ref('');

const taskStatusText: Record<string, string> = {
  pending: '待完成',
  completed: '已完成',
  overdue: '已超期',
};

const totalMinutes = computed(() => plan.value?.tasks.reduce((n, t) => n + t.minutes, 0) ?? 0);
const rate = computed(() => progress.value?.completionRate ?? null);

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

async function generate() {
  busy.value = true;
  errorText.value = '';
  adjustMessage.value = '';
  jobText.value = '正在创建计划生成任务…';
  try {
    const accepted = await execute(
      'op050',
      {
        body: {
          profileVersion: catalog.profile?.version ?? 1,
          targetDate: targetDate.value,
          dailyMinutes: Number(dailyMinutes.value),
          baseline: [],
        },
      },
      { key: uid() },
    );
    const result = await waitJob(accepted.jobId);
    if (!result) {
      jobText.value = '任务仍在生成，稍后可在下方查看';
      return;
    }
    const id = planIdFromResult(result);
    if (!id) throw new Error('任务已完成，但没有返回计划编号');
    planId.value = id;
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
  try {
    plan.value = await execute('op051', {
      path: { id: planId.value },
      query: { view: view.value, date: localDate() },
    });
    progress.value = await execute('op056', {
      path: { id: planId.value },
      query: { timeRange: 'week' },
    });
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '计划读取失败，请稍后重试';
  }
}

async function setView(next: 'day' | 'week' | 'month') {
  view.value = next;
  await loadPlan();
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
    plan.value = await execute(
      'op053',
      { path: { id: plan.value.id }, body: { version: plan.value.version } },
      { key: uid() },
    );
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '确认计划失败，请稍后重试';
  }
}

async function adjust() {
  if (!plan.value) return;
  busy.value = true;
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
    const adjustedId = planIdFromResult(result);
    if (!adjustedId) throw new Error('调整完成，但没有返回新的计划编号');
    planId.value = adjustedId;
    await router.replace({ query: { ...route.query, planId: adjustedId } });
    await loadPlan();
    if (plan.value?.targetDate && plan.value.targetDate !== previousTarget) {
      adjustMessage.value = `原目标日期已过期，新草稿的目标日期已顺延至 ${plan.value.targetDate}，请在“计划与任务”中确认后生效。`;
    } else if (plan.value?.status === 'draft') {
      adjustMessage.value = '已生成调整后的候选计划，请在“计划与任务”中确认后生效。';
    } else {
      adjustMessage.value = '计划已按进度调整。';
    }
    panel.value = 'main';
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
            <h2>{{ plan ? '计划任务' : '生成候选计划' }}</h2>
            <span class="muted small">{{ jobText }}</span>
          </div>

          <div v-if="!plan" class="dash-toolbar">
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
            <button
              class="btn secondary"
              :disabled="!plan"
              @click="confirmPlan"
              v-if="plan.status === 'draft'"
            >
              确认这份计划
            </button>
            <button class="btn secondary" @click="loadPlan">刷新</button>
          </div>

          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          <p v-if="adjustMessage" class="dash-success">{{ adjustMessage }}</p>
          <p class="dash-notice">
            计划生成需要一些时间。候选计划确认后生效，任务完成情况会自动保存。
          </p>
        </section>

        <section v-if="plan" class="card">
          <div class="card-heading">
            <h2>任务清单</h2>
            <span class="muted small"
              >{{ plan.tasks.length }} 项 · 合计 {{ totalMinutes }} 分钟</span
            >
          </div>
          <div v-if="!plan.tasks.length" class="dash-empty">
            <h3>这个视图还没有任务</h3>
            <p>换一个视图，或调整目标日期后重新生成。</p>
          </div>
          <div v-else class="dash-list">
            <div v-for="task in plan.tasks" :key="task.id" class="dash-row">
              <div class="dash-row-main">
                <div class="dash-row-title">
                  {{ task.content || '学习任务' }}
                  <span class="tag">{{ taskStatusText[task.status] || task.status }}</span>
                </div>
                <div class="dash-row-meta">{{ task.scheduledDate }} · {{ task.minutes }} 分钟</div>
              </div>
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
            <li>计划由服务端按目标日期与每日时长排布。</li>
            <li>候选计划确认后才进入执行状态。</li>
            <li>完成情况会进入学习数据页的统计。</li>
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
</style>
