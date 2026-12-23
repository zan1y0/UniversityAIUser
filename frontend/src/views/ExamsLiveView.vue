<script setup lang="ts">
import { useClickGuard } from '../composables/useClickGuard';
import { createDebouncedSaveQueue } from '../composables/debouncedSaveQueue';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { scoringRubricLabel } from '../domain/scoring';
import { apiDiscipline, majors } from '../domain/majors';
import { useAppStore } from '../stores/app';
import type {
  ActiveExamSession,
  Answer,
  ExamResult,
  ExamSession,
  Paper,
  PaperPage,
  Question,
  Ranking,
} from '../api/generated';

const workspacePanel = ref('main');
const app = useAppStore();
const subjects = [
  { value: 'politics', label: '政治' },
  { value: 'english', label: '英语' },
  { value: 'math', label: '数学' },
  { value: 'professional', label: '专业课' },
] as const;
const professionalDisciplines = majors.map((item) => ({ value: item.api, label: item.label }));
// 模考结果里的 weakSubjectIds 是科目 UUID，展示前映射为中文科目名，避免把内部编号直接显示给用户。
const SUBJECT_NAMES: Record<string, string> = {
  '30000000-0000-4000-8000-000000000001': '数学',
  '30000000-0000-4000-8000-000000000002': '英语',
  '30000000-0000-4000-8000-000000000003': '政治',
};
function weakSubjectName(id: string): string {
  return SUBJECT_NAMES[id] ?? '其他科目';
}
type Subject = (typeof subjects)[number]['value'];

const subject = ref<Subject>('politics');
const PAPER_TYPES = ['自编模拟卷', '考研真题'] as const;
const examType = ref<string>(PAPER_TYPES[0]);
const professionalDiscipline = ref<string>(
  apiDiscipline(app.major?.discipline ?? '') ?? majors[0]?.api ?? '',
);
const yearText = ref('');
const papers = ref<Paper[]>([]);
const activeSessions = ref<ActiveExamSession[]>([]);
const nowMs = ref(Date.now());
const session = ref<ExamSession | null>(null);
const result = ref<ExamResult | null>(null);
const ranking = ref<Ranking | null>(null);
const answers = ref<Record<string, Answer>>({});
const versions = ref<Record<string, number>>({});
const activeId = ref('');
const remaining = ref(0);
const busy = ref(false);
const errorText = ref('');
const notice = ref('');
let clock = 0;
let pageClock = 0;
let offset = 0;

const stage = computed<'list' | 'taking' | 'scoring' | 'done'>(() => {
  if (
    result.value &&
    result.value.scoringStatus !== 'queued' &&
    result.value.scoringStatus !== 'running'
  )
    return 'done';
  if (result.value) return 'scoring';
  if (session.value) return 'taking';
  return 'list';
});
watch(stage, () => {
  workspacePanel.value = 'main';
});
const answeredCount = computed(() => Object.keys(answers.value).length);
const totalQuestions = computed(() => session.value?.questions.length ?? 0);
const unansweredCount = computed(() => Math.max(0, totalQuestions.value - answeredCount.value));
const submitDialog = ref<HTMLDialogElement | null>(null);
const currentIndex = computed(() => {
  const list = session.value?.questions ?? [];
  return list.findIndex((q) => q.id === activeId.value);
});
const clockText = computed(() => durationText(remaining.value));
const resumable = computed(() =>
  activeSessions.value.filter((item) => Date.parse(item.deadlineAt) > nowMs.value),
);
const active = computed<Question | null>(
  () => session.value?.questions.find((q) => q.id === activeId.value) ?? null,
);
const subjectLabel = computed(
  () => subjects.find((s) => s.value === subject.value)?.label ?? subject.value,
);
function paperSubjectLabel(value: string): string {
  return subjects.find((s) => s.value === value)?.label ?? value;
}
function paperDisciplineLabel(value: string): string {
  return professionalDisciplines.find((item) => item.value === value)?.label ?? value;
}
const emptyHint = computed(() => {
  if (yearText.value) return `年份 ${yearText.value} 没有试卷，清空年份后再试。`;
  if (subject.value === 'professional')
    return `专业类别「${paperDisciplineLabel(professionalDiscipline.value)}」暂无专业课模拟卷，换一个专业类别再试。`;
  if (examType.value === PAPER_TYPES[0])
    return '当前科目暂无模拟卷，换一个科目或切换试卷类型再试。';
  return '当前筛选条件下暂无试卷，换一个科目或切换试卷类型再试。';
});

function uid(): string {
  return crypto.randomUUID();
}

function message(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function savedOf(questionId: string): { answer: Answer; version: number } | null {
  const local = answers.value[questionId];
  return local ? { answer: local, version: versions.value[questionId] ?? 0 } : null;
}

function durationText(seconds: number): string {
  const s = Math.max(0, seconds);
  const m = Math.floor(s / 60);
  const sec = s % 60;
  return `${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
}

function resumeClockText(item: ActiveExamSession): string {
  return durationText(Math.floor((Date.parse(item.deadlineAt) - nowMs.value) / 1000));
}

function activeFor(paper: Paper): ActiveExamSession | undefined {
  return resumable.value.find((item) => item.paperVersionId === paper.versionId);
}

function tick() {
  if (!session.value) return;
  const deadline = Date.parse(session.value.deadlineAt);
  remaining.value = Math.floor((deadline - (Date.now() - offset)) / 1000);
}

async function search() {
  if (busy.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    const query = {
      subject: subject.value,
      examType: examType.value.trim() || '考研真题',
      ...(subject.value === 'professional' && professionalDiscipline.value
        ? { discipline: professionalDiscipline.value }
        : {}),
      ...(yearText.value ? { year: Number(yearText.value) } : {}),
    };
    const page = (await execute('op057', { query })) as unknown as PaperPage;
    papers.value = page.items;
    activeSessions.value = page.activeSessions ?? [];
    nowMs.value = Date.now();
  } catch (error) {
    errorText.value = message(error, '试卷读取失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

function enterSession(created: ExamSession) {
  if (clock) clearInterval(clock);
  session.value = created;
  answers.value = {};
  versions.value = {};
  for (const saved of created.answers) {
    if (saved.answer) answers.value[saved.questionId] = saved.answer;
    versions.value[saved.questionId] = saved.version;
  }
  result.value = null;
  ranking.value = null;
  activeId.value = created.questions[0]?.id ?? '';
  offset = Date.now() - Date.parse(created.serverTime);
  tick();
  clock = window.setInterval(tick, 1000);
}

async function start(paper: Paper) {
  if (busy.value) return;
  busy.value = true;
  errorText.value = '';
  notice.value = '';
  try {
    const requestId = uid();
    const created = await execute(
      'op058',
      { body: { paperVersionId: paper.versionId, requestId } },
      { key: requestId },
    );
    enterSession(created);
  } catch (error) {
    errorText.value = message(error, '开始模考失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function resume(item: ActiveExamSession) {
  if (busy.value) return;
  busy.value = true;
  errorText.value = '';
  notice.value = '';
  try {
    const restored = await execute('op059', { path: { id: item.id } });
    enterSession(restored);
  } catch (error) {
    errorText.value = message(error, '继续模考失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function resumePaper(paper: Paper) {
  const current = activeFor(paper);
  if (current) await resume(current);
}

function choose(question: Question, optionId: string) {
  if (busy.value || remaining.value <= 0) return;
  if (question.kind === 'multipleChoice') {
    const current = answers.value[question.id];
    const picked = current && current.kind === 'multipleChoice' ? [...current.optionIds] : [];
    const next = picked.includes(optionId)
      ? picked.filter((id) => id !== optionId)
      : [...picked, optionId];
    if (!next.length) return;
    answers.value[question.id] = { kind: 'multipleChoice', optionIds: next };
  } else {
    answers.value[question.id] = { kind: 'singleChoice', optionId };
  }
  saveQueue.schedule(
    question.id,
    JSON.parse(JSON.stringify(answers.value[question.id]!)) as Answer,
  );
}

function isChosen(question: Question, optionId: string): boolean {
  const saved = savedOf(question.id);
  if (!saved) return false;
  if (saved.answer.kind === 'singleChoice') return saved.answer.optionId === optionId;
  if (saved.answer.kind === 'multipleChoice') return saved.answer.optionIds.includes(optionId);
  return false;
}

const saveController = new AbortController();
const saveQueue = createDebouncedSaveQueue<string, Answer>(
  async (questionId, answer) => {
    const current = session.value;
    if (!current) return;
    const requestId = uid();
    const stored = await execute(
      'op060',
      {
        path: { id: current.id, qid: questionId },
        body: { answer, version: versions.value[questionId] ?? 0, requestId },
      },
      { key: requestId, signal: saveController.signal },
    );
    versions.value[questionId] = stored.version;
    // 保存答案会更新会话版本；交卷必须使用最新版本。
    const refreshed = await execute(
      'op059',
      { path: { id: current.id } },
      { signal: saveController.signal },
    );
    if (session.value?.id === current.id) session.value = refreshed;
    notice.value = `答案已保存 · ${new Date().toLocaleTimeString('zh-CN', { hour12: false })}`;
  },
  500,
  (error) => {
    errorText.value = message(error, '答案保存失败，请重试');
  },
);
const startGuard = useClickGuard(start, { cooldown: 800 });
const submitGuard = useClickGuard(submit, { cooldown: 800 });

function openSubmit() {
  if (!session.value || busy.value) return;
  submitDialog.value?.showModal();
}

function confirmSubmit() {
  submitDialog.value?.close();
  void submitGuard.trigger();
}

async function submit() {
  if (!session.value || busy.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    await saveQueue.flush();
    const submitted = await execute(
      'op061',
      { path: { id: session.value.id }, body: { version: session.value.version } },
      { key: uid() },
    );
    if (submitted && typeof submitted === 'object' && 'scoringStatus' in submitted) {
      result.value = submitted as unknown as ExamResult;
    }
    if (clock) clearInterval(clock);
    await pollResult();
  } catch (error) {
    errorText.value = message(error, '交卷失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function pollResult() {
  if (!session.value) return;
  for (let i = 0; i < 15; i += 1) {
    const current = await execute('op062', { path: { id: session.value.id } });
    result.value = current;
    if (['completed', 'failed', 'failed_retryable'].includes(current.scoringStatus)) break;
    await new Promise((resolve) => setTimeout(resolve, 1500));
  }
  if (result.value?.scoringStatus === 'completed') await loadRanking();
}

async function loadRanking() {
  if (!session.value) return;
  const paper = papers.value.find((item) => item.versionId === session.value?.paperVersionId);
  if (!paper) return;
  try {
    ranking.value = await execute('op063', {
      path: { id: paper.id },
      query: { paperVersionId: session.value.paperVersionId },
    });
  } catch {
    ranking.value = null;
  }
}

function go(step: number) {
  const list = session.value?.questions ?? [];
  const index = list.findIndex((q) => q.id === activeId.value);
  const target = list[index + step];
  if (target) activeId.value = target.id;
}

function canGo(step: number): boolean {
  const list = session.value?.questions ?? [];
  const index = list.findIndex((q) => q.id === activeId.value);
  return index + step >= 0 && index + step < list.length;
}

function reset() {
  if (busy.value) return;
  if (clock) clearInterval(clock);
  session.value = null;
  result.value = null;
  ranking.value = null;
  answers.value = {};
  versions.value = {};
  activeId.value = '';
  notice.value = '';
  void search();
}

onMounted(() => {
  void search();
  pageClock = window.setInterval(() => {
    nowMs.value = Date.now();
  }, 1000);
});
onBeforeUnmount(() => {
  saveQueue.cancel();
  saveController.abort();
  if (clock) clearInterval(clock);
  if (pageClock) clearInterval(pageClock);
});
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>模考与估分<span class="strip-sep">·</span>{{ subjectLabel }}
      <span class="strip-sep">·</span>{{ examType }}
    </div>
    <div class="strip-right" :class="{ 'strip-warn': stage === 'taking' && remaining < 300 }">
      <template v-if="stage === 'taking'">剩余 {{ clockText }}</template>
      <template v-else-if="stage === 'scoring'">评分中…</template>
      <template v-else-if="stage === 'done'">已出分</template>
      <template v-else>{{ papers.length }} 份试卷</template>
    </div>
  </div>

  <WorkspacePanels
    v-model="workspacePanel"
    :tabs="[
      { id: 'main', label: '试卷与作答' },
      { id: 'secondary', label: '答题卡与考试说明' },
    ]"
    ><template #main
      ><div class="panel-content">
        <template v-if="stage === 'list'">
          <section v-if="resumable.length" class="card resume-card">
            <div class="card-heading">
              <h2>继续未完成的模考</h2>
              <span class="muted small">{{ resumable.length }} 场进行中</span>
            </div>
            <p class="resume-hint">检测到进行中的考试，退出后仍可接着作答。</p>
            <div class="dash-list">
              <div v-for="item in resumable" :key="item.id" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ item.title }}</div>
                  <div class="dash-row-meta">
                    {{ paperSubjectLabel(item.subject) }} · {{ item.examType }} · 已答 {{ item.answeredCount }}/{{
                      item.questionCount
                    }}
                    题 · 剩余 {{ resumeClockText(item) }}
                  </div>
                </div>
                <button class="btn dash-row-btn" :disabled="busy" @click="resume(item)">
                  继续考试
                </button>
              </div>
            </div>
          </section>
          <section class="card">
            <div class="card-heading">
              <h2>选择试卷</h2>
              <span class="muted small">{{ papers.length }} 份可考</span>
            </div>
            <div class="dash-toolbar">
              <label class="field">
                <span>科目</span>
                <select v-model="subject">
                  <option v-for="s in subjects" :key="s.value" :value="s.value">
                    {{ s.label }}
                  </option>
                </select>
              </label>
              <label v-if="subject === 'professional'" class="field">
                <span>专业类别</span>
                <select v-model="professionalDiscipline">
                  <option v-for="item in professionalDisciplines" :key="item.value" :value="item.value">
                    {{ item.label }}
                  </option>
                </select>
              </label>
              <label class="field">
                <span>试卷类型</span>
                <select v-model="examType">
                  <option v-for="t in PAPER_TYPES" :key="t" :value="t">{{ t }}</option>
                </select>
              </label>
              <label class="field field-narrow">
                <span>年份（可选）</span>
                <input v-model="yearText" inputmode="numeric" placeholder="留空不限" />
              </label>
              <button class="btn" :disabled="busy" @click="search">查询试卷</button>
            </div>
            <p v-if="errorText" class="dash-error">{{ errorText }}</p>
            <div v-if="!papers.length" class="dash-empty">
              <h3>没有匹配的试卷</h3>
              <p>{{ emptyHint }}</p>
            </div>
            <div v-else class="dash-list">
              <div v-for="paper in papers" :key="paper.id" class="dash-row paper-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ paper.title }}</div>
                  <div class="dash-row-meta">
                    {{ paperSubjectLabel(paper.subject) }}
                    <template v-if="paper.discipline">
                      · {{ paperDisciplineLabel(paper.discipline) }}
                    </template>
                    · {{ paper.examType }} · {{ paper.year }} ·
                    {{ paper.questionCount }} 题 · {{ paper.durationMinutes }} 分钟 · 满分
                    {{ paper.maxScore }}
                  </div>
                </div>
                <div class="paper-actions">
                  <RouterLink
                    :to="{
                      name: 'exams-records',
                      query: { paperId: paper.id, paperVersionId: paper.versionId },
                    }"
                    class="btn secondary dash-row-btn"
                  >
                    我的作答
                  </RouterLink>
                  <button
                    v-if="activeFor(paper)"
                    class="btn dash-row-btn"
                    :disabled="busy"
                    @click="resumePaper(paper)"
                  >
                    继续考试
                  </button>
                  <button
                    v-else
                    class="btn secondary dash-row-btn"
                    :disabled="busy"
                    @click="startGuard.trigger(paper)"
                  >
                    开始模考
                  </button>
                </div>
              </div>
            </div>
          </section>
        </template>

        <template v-else-if="stage === 'taking' && active">
          <section class="card">
            <div class="card-heading">
              <h2>第 {{ currentIndex + 1 }} / {{ totalQuestions }} 题</h2>
              <span class="muted small">{{ active.kind }} · {{ active.maxScore }} 分</span>
            </div>
            <p class="question-head">{{ active.stem }}</p>
            <div class="dash-list">
              <button
                v-for="option in active.options"
                :key="option.id"
                class="option"
                :class="{ chosen: isChosen(active, option.id) }"
                @click="choose(active, option.id)"
              >
                <span class="option-key">{{ option.id }}</span
                >{{ option.text }}
              </button>
            </div>
            <div class="dash-toolbar exam-toolbar">
              <button class="btn secondary" :disabled="!canGo(-1)" @click="go(-1)">上一题</button>
              <button class="btn secondary" :disabled="!canGo(1)" @click="go(1)">下一题</button>
              <span class="muted small exam-notice">{{ notice }}</span>
              <button class="btn exam-submit" :disabled="busy" @click="openSubmit">提前交卷</button>
            </div>
            <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          </section>
        </template>

        <template v-else-if="stage === 'scoring'">
          <section class="card">
            <div class="card-heading">
              <h2>正在评分</h2>
              <span class="muted small">异步评分</span>
            </div>
            <p class="dash-notice">客观题即时判分，主观题按评分口径估算，出分后这里会自动更新。</p>
          </section>
        </template>

        <template v-else>
          <section class="card">
            <div class="card-heading">
              <h2>本次成绩</h2>
              <span class="muted small">{{ scoringRubricLabel(result?.rubricVersion) }}</span>
            </div>
            <div class="exam-result">
              <div class="score-circle">
                <b>{{ result?.totalScore ?? '—' }}</b>
                <small>满分 {{ result?.maxScore ?? '—' }}</small>
              </div>
              <ul class="rail-stats exam-stats">
                <li>
                  <span>客观题</span><b>{{ result?.objectiveScore ?? '—' }}</b>
                </li>
                <li>
                  <span>主观题估算</span><b>{{ result?.subjectiveEstimate ?? '—' }}</b>
                </li>
                <li>
                  <span>已作答</span><b>{{ answeredCount }}/{{ totalQuestions }}</b>
                </li>
                <li>
                  <span>我的排名</span
                  ><b>{{ ranking?.myRank ? `第 ${ranking.myRank} 名` : '—' }}</b>
                </li>
              </ul>
            </div>
            <div v-if="result?.dimensions.length" class="dash-list">
              <div v-for="dim in result.dimensions" :key="dim.name" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ dim.name }}</div>
                  <div class="dash-row-meta">{{ dim.feedback }}</div>
                </div>
                <span class="dash-row-col">{{ dim.score }}/{{ dim.maxScore }}</span>
              </div>
            </div>
            <div class="dash-toolbar">
              <button class="btn secondary" @click="reset">再考一场</button>
            </div>
          </section>
          <section v-if="ranking?.items.length" class="card">
            <div class="card-heading">
              <h2>同卷匿名排名</h2>
              <span class="muted small">{{ ranking.sampleCount }} 人样本</span>
            </div>
            <div class="dash-list">
              <div v-for="entry in ranking.items" :key="entry.rank" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">
                    第 {{ entry.rank }} 名 · {{ entry.anonymousName }}
                  </div>
                  <div class="dash-row-meta">
                    {{ entry.submittedAt.slice(0, 16).replace('T', ' ') }}
                  </div>
                </div>
                <span class="dash-row-col">{{ entry.score }} 分</span>
              </div>
            </div>
          </section>
        </template>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section v-if="stage === 'taking'" class="card rail-card">
          <div class="card-heading"><h2>答题卡</h2></div>
          <div class="answer-sheet">
            <button
              v-for="(q, index) in session?.questions"
              :key="q.id"
              class="sheet-dot"
              :class="{ done: !!savedOf(q.id), active: q.id === activeId }"
              @click="
                activeId = q.id;
                workspacePanel = 'main';
              "
            >
              {{ index + 1 }}
            </button>
          </div>
          <button class="btn block" :disabled="busy" @click="openSubmit">交卷并评分</button>
          <p class="muted small">交卷后不再允许修改答案。</p>
        </section>

        <section v-if="stage === 'list'" class="card rail-card">
          <div class="card-heading"><h2>考前提醒</h2></div>
          <ul class="rail-notes">
            <li>开考后计时按服务端时间校准。</li>
            <li>每选一次自动保存，退出后可在本页继续未完成的考试。</li>
            <li>交卷后客观题即时判分。</li>
          </ul>
        </section>

        <section v-if="stage === 'done'" class="card rail-card">
          <div class="card-heading"><h2>薄弱项</h2></div>
          <p v-if="!result?.weakSubjectIds.length" class="muted small">
            本次没有识别到明显薄弱科目。
          </p>
          <ul v-else class="rail-notes">
            <li v-for="id in result?.weakSubjectIds" :key="id">{{ weakSubjectName(id) }}</li>
          </ul>
          <RouterLink to="/planning" class="btn secondary block">去调整学习计划</RouterLink>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>模考怎么用</h2></div>
          <ul class="rail-notes">
            <li>先用一套真题定基线，再按薄弱项排计划。</li>
            <li>每次模考都会生成成绩快照。</li>
            <li>排名只用同试卷版本样本，不做跨版本比较。</li>
          </ul>
        </section>
      </div></template
    ></WorkspacePanels
  >

  <dialog ref="submitDialog" class="exam-dialog" aria-labelledby="exam-submit-title">
    <h2 id="exam-submit-title">提前交卷</h2>
    <p v-if="unansweredCount" class="exam-dialog-warn">
      还有 {{ unansweredCount }} 题未作答（已作答 {{ answeredCount }}/{{ totalQuestions }}），
      未作答题目不计分。
    </p>
    <p>交卷后不能再修改答案，确认现在交卷并开始评分吗？</p>
    <div class="exam-dialog-actions">
      <button class="btn secondary" type="button" @click="submitDialog?.close()">继续作答</button>
      <button class="btn" type="button" :disabled="busy" @click="confirmSubmit">
        确认提前交卷
      </button>
    </div>
  </dialog>
</template>

<style scoped>
.block {
  width: 100%;
  margin-top: 10px;
}
.field-narrow {
  flex: 0 0 130px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.resume-card {
  border-color: var(--c-accent-ring);
  background: linear-gradient(180deg, var(--c-accent-soft), #fff 85%);
}
.resume-hint {
  margin: 0 0 6px;
  font-size: 12px;
  color: #5f5b54;
}
.exam-toolbar {
  grid-template-columns: auto auto minmax(0, 1fr) auto;
  align-items: center;
}
.exam-notice {
  align-self: center;
}
.exam-submit {
  justify-self: end;
}
.exam-dialog {
  width: 420px;
  max-width: calc(100vw - 32px);
  border: 0;
  border-radius: 14px;
  padding: 24px;
  color: #3c3934;
  box-shadow: 0 20px 80px #0003;
}
.exam-dialog::backdrop {
  background: #15251c66;
}
.exam-dialog h2 {
  margin: 0 0 12px;
  font-size: 17px;
}
.exam-dialog p {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.8;
  color: #5f5b54;
}
.exam-dialog .exam-dialog-warn {
  color: #b45309;
}
.exam-dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}
.dash-row-col {
  min-width: 64px;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.paper-row {
  grid-template-columns: minmax(0, 1fr) auto;
}
.paper-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.stip-warn {
  color: #b45309;
}
.option {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  font-size: 12.5px;
  text-align: left;
  color: #2f2c27;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  cursor: pointer;
}
.option:hover {
  border-color: var(--c-accent-ring);
}
.option.chosen {
  color: var(--c-accent-ink);
  background: var(--c-accent-soft);
  border-color: var(--c-accent-ring);
}
.option-key {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  font-size: 10.5px;
  font-weight: 700;
  color: var(--c-accent);
  background: var(--c-accent-soft);
  border-radius: 6px;
}
.answer-sheet {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 6px;
  margin-bottom: 12px;
}
.sheet-dot {
  height: 28px;
  font-size: 11px;
  color: #80786b;
  background: #f9fafb;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  cursor: pointer;
}
.sheet-dot.done {
  color: var(--c-accent-ink);
  background: var(--c-accent-soft);
  border-color: var(--c-accent-ring);
}
.sheet-dot.active {
  outline: 2px solid var(--c-accent);
  outline-offset: 1px;
}
</style>
