<script setup lang="ts">
// 【答辩】复试训练页面：start() 调 op065 创建面试；submitAnswer() 调 op066 生成评分+追问；finish() 调 op067 生成报告并轮询 op068。
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useAppStore } from '../stores/app';
import type {
  Interview,
  InterviewGuidance,
  InterviewQuestion,
  InterviewReport,
  InterviewTurn,
  Program,
} from '../api/generated';

const modes = [
  { value: 'professional', label: '专业课面试' },
  { value: 'english', label: '英语面试' },
  { value: 'pressure', label: '压力面' },
] as const;
type Mode = (typeof modes)[number]['value'];

const app = useAppStore();
// 复试的 programId 必须是真实院校专业记录 UUID：从后端院校专业目录中选择，而不是让用户手填。
const programId = ref(app.major?.programId ?? '');
const year = ref(app.major?.year ?? 0);
const school = ref(app.major?.schoolName ?? '');
const schools = ref<string[]>([]);
const programs = ref<Program[]>([]);
const programLoading = ref(false);
const optionError = ref('');
let programRequest = 0;
const mode = ref<Mode>('professional');
const language = computed<'zh-CN' | 'en-US'>(() => mode.value === 'english' ? 'en-US' : 'zh-CN');
const duration = ref(15);
const interview = ref<Interview | null>(null);
const question = ref<InterviewQuestion | null>(null);
const turns = ref<InterviewTurn[]>([]);
const report = ref<InterviewReport | null>(null);
const guidance = ref<InterviewGuidance | null>(null);
const answer = ref('');
const busy = ref(false);
const errorText = ref('');
const progressTitle = ref('');
const progressDetail = ref('');
const elapsed = ref(0);
let progressTimer: ReturnType<typeof setInterval> | undefined;
const demoReport = ref<InterviewReport | null>(null);
const progressVisible = computed(() => busy.value && !!progressTitle.value);

function startProgress(title: string, detail: string) {
  progressTitle.value = title;
  progressDetail.value = detail;
  elapsed.value = 0;
  if (progressTimer) clearInterval(progressTimer);
  progressTimer = setInterval(() => {
    elapsed.value += 1;
  }, 1000);
}

function updateProgress(title: string, detail: string) {
  progressTitle.value = title;
  progressDetail.value = detail;
}

function stopProgress() {
  if (progressTimer) clearInterval(progressTimer);
  progressTimer = undefined;
  progressTitle.value = '';
  progressDetail.value = '';
  elapsed.value = 0;
}

function sleep(ms: number) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** 将多条建议规整为一句中文列举，避免出现「？；」这类标点拼接。 */
function suggestionText(list: string[]): string {
  const items = (list || [])
    .map((item) => item.trim().replace(/[。；;，,？?！!]+$/u, ''))
    .filter(Boolean);
  return items.length ? `${items.join('；')}。` : '';
}

/** 等待后台生成任务完成；模型生成通常需要十几到几十秒，期间持续刷新等待提示，避免过早判定失败。 */
async function waitForJob(jobId: string, title: string, detail: string, timeoutMs = 300000) {
  const started = Date.now();
  for (;;) {
    const job = await execute('op009', { path: { id: jobId } });
    updateProgress(title, detail);
    if (job.status === 'completed') return job;
    if (['failed', 'failed_retryable', 'cancelled'].includes(job.status))
      throw new Error(job.error?.message || '生成失败，请稍后重试');
    if (Date.now() - started > timeoutMs)
      throw new Error('生成耗时较长，任务仍在后台处理，请稍后刷新查看结果');
    await sleep(800);
  }
}

const reportStatusText = computed(() => {
  const status = report.value?.status;
  if (status === 'completed') return '评分完成';
  if (status === 'failed' || status === 'failed_retryable') return '生成失败';
  if (status === 'running') return 'AI 评分中…';
  return 'AI 评分排队中…';
});

const reportPending = computed(
  () => !!report.value && ['queued', 'running'].includes(report.value.status),
);

/** 面试总评：优先使用模型生成的 summary；历史报告缺失时按维度评分生成可读总结。 */
const reportSummary = computed(() => {
  const current = report.value;
  if (!current) return '';
  const stored = (current.summary ?? '').trim();
  if (stored) return stored;
  if (current.status !== 'completed') return '';
  const dimensions = current.dimensions.filter((item) => item.maxScore > 0);
  if (!dimensions.length) return '';
  const totalScore = dimensions.reduce((sum, item) => sum + Math.min(item.maxScore, Math.max(0, item.score)), 0);
  const totalMax = dimensions.reduce((sum, item) => sum + item.maxScore, 0);
  const average = Math.round((totalScore / totalMax) * 100);
  const sorted = [...dimensions].sort((a, b) => a.score / a.maxScore - b.score / b.maxScore);
  const weakest = sorted[0];
  const strongest = sorted[sorted.length - 1];
  if (dimensions.length > 1 && strongest.name !== weakest.name) {
    return `本次复试各维度平均得分约 ${average}%。其中「${strongest.name}」表现相对较好，「${weakest.name}」还有较大提升空间。建议结合下方各维度反馈，补充具体项目细节、技术栈与个人贡献，并按“背景—任务—行动—结果”组织回答。`;
  }
  const percent = Math.round((strongest.score / strongest.maxScore) * 100);
  return `本次复试各维度平均得分约 ${average}%。其中「${strongest.name}」得分率约 ${percent}%。建议结合下方各维度反馈，补充具体项目细节、技术栈与个人贡献，并按“背景—任务—行动—结果”组织回答。`;
});

const programChoices = computed(() => {
  const list = programs.value.map((p) => ({
    id: p.id,
    label: p.programName || p.major || '未命名专业',
  }));
  const currentId = app.major?.programId;
  const sameSchool = !school.value || !app.major?.schoolName || school.value === app.major.schoolName;
  if (currentId && sameSchool && !list.some((item) => item.id === currentId))
    list.unshift({
      id: currentId,
      label: `${app.major?.schoolName ? `${app.major.schoolName} · ` : ''}${app.major?.programName ?? app.major?.label ?? '当前目标专业'}`,
    });
  return list;
});

async function loadSchools() {
  optionError.value = '';
  try {
    const options = await execute(
      'schoolOptions',
      year.value ? { query: { year: year.value } } : {},
    );
    schools.value = options.schools ?? [];
    if (!year.value && options.selectedYear) year.value = options.selectedYear;
    if (!schools.value.length) {
      optionError.value = '后端暂无可选的院校专业目录，请先到「个人档案」确认目标专业或稍后重试。';
      return;
    }
    if (!school.value && schools.value.length === 1) school.value = schools.value[0];
    await loadPrograms();
  } catch (error) {
    optionError.value = error instanceof ApiError ? error.message : '院校专业目录读取失败，请稍后重试';
  }
}

async function loadPrograms(preferredId = programId.value) {
  const request = ++programRequest;
  optionError.value = '';
  if (!school.value) {
    programs.value = [];
    return;
  }
  const requestedYear = year.value || app.major?.year;
  if (!requestedYear) return;
  programLoading.value = true;
  try {
    const result = await execute('op019', {
      query: {
        year: requestedYear,
        school: school.value,
        schoolExact: true,
        page: 1,
        pageSize: 100,
      },
    });
    if (request !== programRequest) return;
    programs.value = result.items;
    if (preferredId && programs.value.some((p) => p.id === preferredId)) programId.value = preferredId;
    else if (!programChoices.value.some((item) => item.id === programId.value)) programId.value = '';
  } catch (error) {
    if (request !== programRequest) return;
    programs.value = [];
    optionError.value = error instanceof ApiError ? error.message : '院校专业读取失败，请稍后重试';
  } finally {
    if (request === programRequest) programLoading.value = false;
  }
}

function onSchoolChange() {
  programId.value = '';
  void loadPrograms('');
}

function resetInterview() {
  interview.value = null;
  question.value = null;
  turns.value = [];
  report.value = null;
  guidance.value = null;
  answer.value = '';
  errorText.value = '';
  stopProgress();
  demoReport.value = null;
  void loadPrograms(programId.value);
}

onMounted(() => {
  void loadSchools();
});

onBeforeUnmount(() => {
  if (progressTimer) clearInterval(progressTimer);
});

watch(
  () => app.major?.programId,
  (id) => {
    if (!id || interview.value) return;
    const changed = id !== programId.value;
    if (app.major?.schoolName) school.value = app.major.schoolName;
    if (app.major?.year) year.value = app.major.year;
    programId.value = id;
    if (changed) void loadPrograms(id);
  },
);

async function loadDemoReport(index: number) {
  busy.value = true;
  errorText.value = '';
  try {
    demoReport.value = await execute('op068', { path: { id: `a1000000-0000-4000-8000-00000000000${index + 2}` } });
  } catch (error) {
    errorText.value = msg(error, '当前环境没有演示复试报告');
  } finally {
    busy.value = false;
  }
}

function uid(): string {
  return crypto.randomUUID();
}
function msg(error: unknown, fallback: string): string {
  if (error instanceof ApiError && error.message) return error.message;
  if (error instanceof Error && error.message) return error.message;
  return fallback;
}

async function loadGuidance() {
  if (!programId.value.trim()) return;
  try {
    guidance.value = await execute('op070', {
      query: { type: 'etiquette', programId: programId.value.trim() },
    });
  } catch {
    guidance.value = null;
  }
}

async function start() {
  if (!programId.value.trim()) {
    errorText.value = school.value ? '请选择报考专业后再开始复试' : '请选择报考院校和专业后再开始复试';
    return;
  }
  if (!programChoices.value.some((item) => item.id === programId.value.trim())) {
    errorText.value = '请选择列表中的有效院校专业';
    return;
  }
  busy.value = true;
  errorText.value = '';
  startProgress('正在准备复试问题…', '正在创建面试会话');
  try {
    interview.value = await execute(
      'op065',
      {
        body: {
          programId: programId.value.trim(),
          mode: mode.value,
          language: language.value,
          duration: Number(duration.value) * 60,
          consent: true,
        },
      },
      { key: uid() },
    );
    question.value = interview.value.firstQuestion;
    turns.value = [];
    report.value = null;
    void loadGuidance();
  } catch (error) {
    errorText.value = msg(error, '创建复试失败，请稍后重试');
  } finally {
    stopProgress();
    busy.value = false;
  }
}

async function submitAnswer() {
  const content = answer.value.trim();
  if (!content || !interview.value) return;
  busy.value = true;
  errorText.value = '';
  startProgress(
    'AI 正在生成追问和评分',
    '正在结合你的回答评估表现并生成下一轮追问，通常需要 10–30 秒，请勿关闭页面',
  );
  try {
    const requestId = uid();
    const accepted = await execute(
      'op066',
      { path: { id: interview.value.id }, body: { text: content, requestId } },
      { key: requestId },
    );
    const job = await waitForJob(
      accepted.jobId,
      'AI 正在生成追问和评分',
      '正在结合你的回答评估表现并生成下一轮追问，通常需要 10–30 秒，请勿关闭页面',
    );
    const turn = job.result as unknown as InterviewTurn | null;
    if (!turn || turn.kind !== 'interviewTurn') throw new Error('追问结果格式异常，请重试');
    turns.value = [...turns.value, turn];
    question.value = turn.followup;
    answer.value = '';
    // 追问落库会同时把会话版本 +1，前端同步版本，结束复试时携带的 version 才与数据库一致。
    if (interview.value) interview.value = { ...interview.value, version: interview.value.version + 1 };
  } catch (error) {
    errorText.value = msg(error, '提交回答失败，请稍后重试');
  } finally {
    stopProgress();
    busy.value = false;
  }
}

async function finish() {
  if (!interview.value) return;
  const interviewId = interview.value.id;
  busy.value = true;
  errorText.value = '';
  startProgress(
    'AI 正在生成面试总结',
    '正在汇总各轮回答并生成维度评分与建议，通常需要 20–40 秒，请勿关闭页面',
  );
  try {
    const accepted = await execute(
      'op067',
      { path: { id: interviewId }, body: { version: interview.value.version } },
      { key: uid() },
    );
    // 后端已受理结束请求，会话状态立即置为 finished，避免生成失败后前端仍停留在作答界面。
    if (interview.value) {
      interview.value = { ...interview.value, status: 'finished', version: interview.value.version + 1 };
    }
    question.value = null;
    // 先拉取一次 queued 状态的报告，让总结卡片尽早出现占位与生成提示。
    try {
      report.value = await execute('op068', { path: { id: interviewId } });
    } catch {
      /* 报告尚未创建时忽略，后续继续轮询 */
    }
    await waitForJob(
      accepted.jobId,
      'AI 正在生成面试总结',
      '正在汇总各轮回答并生成维度评分与建议，通常需要 20–40 秒，请勿关闭页面',
    );
    updateProgress('正在整理面试总结', '评分已生成，正在读取最终报告…');
    for (let i = 0; i < 60; i += 1) {
      const current = await execute('op068', { path: { id: interviewId } });
      report.value = current;
      if (['completed', 'failed', 'failed_retryable'].includes(current.status)) break;
      await sleep(1000);
    }
    if (report.value?.status === 'failed' || report.value?.status === 'failed_retryable')
      errorText.value = '面试总结生成失败，请稍后点击“再开一场”后重试';
  } catch (error) {
    errorText.value = msg(error, '结束复试失败，请稍后重试');
  } finally {
    stopProgress();
    busy.value = false;
  }
}
</script>

<template>
  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '复试训练' },
      { id: 'secondary', label: '表达建议' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section v-if="!interview" class="card">
          <div class="card-heading">
            <h2>开始一场模拟面试</h2>
          </div>
          <div class="dash-toolbar">
            <label class="field">
              <span>报考院校</span>
              <select v-model="school" :disabled="busy || programLoading || !schools.length" @change="onSchoolChange">
                <option value="" disabled>{{ schools.length ? '请选择院校' : '暂无可选院校' }}</option>
                <option v-for="name in schools" :key="name" :value="name">{{ name }}</option>
              </select>
            </label>
            <label class="field">
              <span>报考专业</span>
              <select
                v-model="programId"
                :disabled="busy || programLoading || !school || !programChoices.length"
              >
                <option value="" disabled>
                  {{ !school ? '请先选择院校' : programLoading ? '正在加载专业…' : '请选择专业' }}
                </option>
                <option v-for="item in programChoices" :key="item.id" :value="item.id">
                  {{ item.label }}
                </option>
              </select>
            </label>
            <label class="field">
              <span>模式</span>
              <select v-model="mode">
                <option v-for="m in modes" :key="m.value" :value="m.value">{{ m.label }}</option>
              </select>
            </label>
            <label class="field field-narrow">
              <span>时长</span>
              <input v-model.number="duration" type="number" min="5" max="60" />
            </label>
            <button class="btn" :disabled="busy || programLoading || !programId" @click="start">
              {{ busy && progressTitle ? '准备中…' : '开始复试' }}
            </button>
          </div>
          <div v-if="progressVisible" class="interview-progress" role="status" aria-live="polite">
            <span class="spinner" aria-hidden="true"></span>
            <div>
              <strong>{{ progressTitle }}</strong>
              <span class="muted small">{{ progressDetail }} · 已用时 {{ elapsed }} 秒</span>
            </div>
          </div>
          <p v-if="optionError" class="dash-error">{{ optionError }}</p>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          <p class="dash-notice">
            面试由服务端按院校专业出题，回答后生成追问，结束后出维度评分与建议。
          </p>
          <div v-if="app.user?.id === '10000000-0000-4000-8000-000000000001'" class="dash-toolbar">
            <button class="btn secondary" :disabled="busy" @click="loadDemoReport(1)">专业复试示例</button>
            <button class="btn secondary" :disabled="busy" @click="loadDemoReport(2)">英语复试示例</button>
          </div>
          <div v-if="demoReport" class="dash-list">
            <p>{{ demoReport.summary }}</p>
            <div v-for="dim in demoReport.dimensions" :key="dim.name" class="dash-row">
              <div class="dash-row-main"><strong>{{ dim.name }}</strong><p>{{ dim.feedback }}</p></div>
              <span>{{ dim.score }}/{{ dim.maxScore }}</span>
            </div>
          </div>
        </section>

        <template v-else>
          <section class="card">
            <div class="card-heading">
              <h2>{{ question ? '当前问题' : '面试已结束' }}</h2>
              <span class="muted small">{{
                interview.status === 'finished' ? '已结束' : '进行中'
              }}</span>
            </div>
            <p v-if="question" class="interview-prompt">{{ question.text }}</p>
            <p v-else class="muted">这场面试已经结束，可以查看总结或再开一场。</p>
            <label v-if="question" class="field">
              <span>你的回答</span>
              <textarea
                v-model="answer"
                rows="4"
                :disabled="busy"
                placeholder="先给结论，再补两点依据"
              ></textarea>
            </label>
            <div class="dash-toolbar">
              <button
                v-if="question"
                class="btn"
                :disabled="busy || !answer.trim()"
                @click="submitAnswer"
              >
                {{ busy && progressTitle ? 'AI 生成中…' : '提交回答' }}
              </button>
              <button class="btn secondary" :disabled="busy || !turns.length" @click="finish">
                {{ busy && progressTitle ? '生成总结中…' : '结束并看总结' }}
              </button>
              <button v-if="!question" class="btn" :disabled="busy" @click="resetInterview">
                再开一场
              </button>
            </div>
            <div v-if="progressVisible" class="interview-progress" role="status" aria-live="polite">
              <span class="spinner" aria-hidden="true"></span>
              <div>
                <strong>{{ progressTitle }}</strong>
                <span class="muted small">{{ progressDetail }} · 已用时 {{ elapsed }} 秒</span>
              </div>
            </div>
            <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          </section>

          <section v-if="turns.length" class="card">
            <div class="card-heading">
              <h2>回答记录</h2>
              <span class="muted small">{{ turns.length }} 轮</span>
            </div>
            <div class="dash-list">
              <div v-for="turn in turns" :key="turn.id" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ turn.transcript.slice(0, 40) }}</div>
                  <div class="dash-row-meta">{{ suggestionText(turn.suggestions) }}</div>
                </div>
              </div>
            </div>
          </section>

          <section v-if="report" class="card">
            <div class="card-heading">
              <h2>面试总结</h2>
              <span class="muted small">{{ reportStatusText }}</span>
            </div>
            <div v-if="reportPending" class="interview-progress" role="status" aria-live="polite">
              <span class="spinner" aria-hidden="true"></span>
              <div>
                <strong>{{ progressVisible ? progressTitle : 'AI 正在生成面试总结' }}</strong>
                <span class="muted small">
                  {{ progressVisible ? progressDetail : '正在汇总各轮回答并生成维度评分与建议，请稍候…' }}
                  <template v-if="progressVisible"> · 已用时 {{ elapsed }} 秒</template>
                </span>
              </div>
            </div>
            <p v-if="reportSummary" class="muted">{{ reportSummary }}</p>
            <p v-else-if="reportPending" class="muted">AI 正在整理总结文字，请稍候…</p>
            <div v-if="report.dimensions.length" class="dash-list">
              <div v-for="dim in report.dimensions" :key="dim.name" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ dim.name }}</div>
                  <div class="dash-row-meta">{{ dim.feedback }}</div>
                </div>
                <span class="dash-row-col">{{ dim.score }}/{{ dim.maxScore }}</span>
              </div>
            </div>
          </section>
        </template>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>复试礼仪</h2></div>
          <p v-if="!guidance" class="muted small">
            选好报考院校和专业后，开始面试时会加载礼仪与流程提示。
          </p>
          <template v-else>
            <p class="dash-kpi-word">{{ guidance.title }}</p>
            <p class="muted small">{{ guidance.content.slice(0, 160) }}</p>
          </template>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>从容表达的小步骤</h2></div>
          <ol class="rail-steps">
            <li><b>听清问题</b><span>没听清就礼貌确认一次。</span></li>
            <li><b>先给结论</b><span>再补两点依据或例子。</span></li>
            <li><b>收住时间</b><span>每问控制在 60–90 秒。</span></li>
          </ol>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>下一步</h2></div>
          <RouterLink to="/news" class="btn secondary block">看院校复试通知</RouterLink>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.block {
  width: 100%;
  margin-top: 8px;
}
.field-narrow {
  flex: 0 0 100px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.interview-prompt {
  margin: 4px 0 12px;
  font-size: 13px;
  line-height: 1.7;
  color: #1f1d19;
}
.interview-progress {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin: 12px 0 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #faf6f1;
  border: 1px solid #efe4d8;
}
.interview-progress div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  line-height: 1.55;
}
.interview-progress strong {
  font-size: 12.5px;
  color: #5b3d25;
}
.interview-progress .muted {
  font-size: 11.5px;
}
.spinner {
  flex: 0 0 auto;
  width: 14px;
  height: 14px;
  margin-top: 2px;
  border: 2px solid #e3d2c0;
  border-top-color: #9a6a43;
  border-radius: 50%;
  animation: interview-spin 0.9s linear infinite;
}
@keyframes interview-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
