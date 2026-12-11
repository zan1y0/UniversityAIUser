<script setup lang="ts">
import { useClickGuard } from '../composables/useClickGuard';
import { createDebouncedSaveQueue } from '../composables/debouncedSaveQueue';
import { track } from '../composables/useBehaviorTracker';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import SelfAssessmentCard from '../components/SelfAssessmentCard.vue';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type {
  Answer,
  ExamResult,
  ExamScoreDimension,
  ExamSession,
  Paper,
  PaperPage,
  Question,
  Ranking,
} from '../api/generated';
import { KIND_LABEL, answerOf, isChoice } from '../domain/answer-input';

const workspacePanel = ref('main');
const subjects = [
  { value: 'politics', label: '政治' },
  { value: 'english', label: '英语' },
  { value: 'math', label: '数学' },
] as const;
type Subject = (typeof subjects)[number]['value'];

const subject = ref<Subject>('politics');
const PAPER_TYPES = ['自编模拟卷', '考研真题'] as const;
const examType = ref<string>(PAPER_TYPES[0]);
const yearText = ref('');
const papers = ref<Paper[]>([]);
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
const timeUp = ref(false);
const assessingId = ref('');
let clock = 0;
let offset = 0;
let autoSubmitAttempts = 0;
// 是否已交卷：未交卷就离开页面记为一次模考中途退出。
let submitted = false;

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
/** 交卷后仍待学生自评的主观题明细。 */
const pendingDims = computed<ExamScoreDimension[]>(() =>
  (result.value?.dimensions ?? []).filter(
    (dim) => dim.questionKind === 'text' && dim.correct === null && dim.score === null,
  ),
);

/** 把答案对象转成可读文本，用于自评时对照参考作答。 */
function answerTextOf(answer?: Answer | null): string {
  if (!answer) return '—';
  if (answer.kind === 'multipleChoice') return answer.optionIds.join('、');
  if (answer.kind === 'singleChoice') return answer.optionId;
  if (answer.kind === 'numeric') return answer.value;
  return answer.content;
}

/** 模考作答里该题的原文，找不到时返回空字符串。 */
function myExamAnswer(questionId?: string | null): string {
  const saved = questionId ? answers.value[questionId] : undefined;
  return saved ? answerTextOf(saved) : '';
}

/**
 * 提交单道主观题的自评：全部主观题自评完成后才结出总分。
 */
async function submitSelf(dim: ExamScoreDimension, payload: { correct: boolean; score: number }) {
  if (!session.value || !dim.questionVersionId) return;
  assessingId.value = dim.questionVersionId;
  errorText.value = '';
  const key = uid();
  try {
    result.value = await execute(
      'op147',
      {
        path: { id: session.value.id },
        body: {
          questionVersionId: dim.questionVersionId,
          correct: payload.correct,
          score: payload.score,
          requestId: key,
        },
      },
      { key },
    );
    if (result.value?.scoringStatus === 'completed') await loadRanking();
  } catch (error) {
    errorText.value = message(error, '自评提交失败，请稍后重试');
  } finally {
    assessingId.value = '';
  }
}
const currentIndex = computed(() => {
  const list = session.value?.questions ?? [];
  return list.findIndex((q) => q.id === activeId.value);
});
const clockText = computed(() => {
  const s = Math.max(0, remaining.value);
  const m = Math.floor(s / 60);
  const sec = s % 60;
  return `${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
});
const active = computed<Question | null>(
  () => session.value?.questions.find((q) => q.id === activeId.value) ?? null,
);
const subjectLabel = computed(
  () => subjects.find((s) => s.value === subject.value)?.label ?? subject.value,
);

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

function tick() {
  if (!session.value) return;
  const deadline = Date.parse(session.value.deadlineAt);
  remaining.value = Math.floor((deadline - (Date.now() - offset)) / 1000);
  if (remaining.value <= 0) autoSubmit();
}

function autoSubmit() {
  if (stage.value !== 'taking' || busy.value || autoSubmitAttempts >= 5) return;
  autoSubmitAttempts += 1;
  timeUp.value = true;
  notice.value = '考试时间到，正在自动交卷…';
  void submit();
}

async function search() {
  if (busy.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    const query = {
      subject: subject.value,
      examType: examType.value.trim() || '考研真题',
      ...(yearText.value ? { year: Number(yearText.value) } : {}),
    };
    const page = (await execute('op057', { query })) as unknown as PaperPage;
    papers.value = page.items;
  } catch (error) {
    errorText.value = message(error, '试卷读取失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function start(paper: Paper) {
  if (busy.value) return;
  busy.value = true;
  errorText.value = '';
  notice.value = '';
  timeUp.value = false;
  autoSubmitAttempts = 0;
  try {
    const requestId = uid();
    const created = await execute(
      'op058',
      { body: { paperVersionId: paper.versionId, requestId } },
      { key: requestId },
    );
    session.value = created;
    answers.value = {};
    versions.value = {};
    drafts.value = {};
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
    // 模考开始与中途离开是逃避率（mockExamEscapeRate）的两个组成部分。
    track(
      'exam_session',
      { phase: 'start', questionCount: created.questions.length },
      { source: 'exams', itemType: 'exam', attemptId: created.id },
    );
    submitted = false;
  } catch (error) {
    errorText.value = message(error, '开始模考失败，请稍后重试');
  } finally {
    busy.value = false;
  }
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

// 主观题和填空题没有选项，用文本框作答；写入作答与选择题共用同一套防抖保存。
// 草稿单独保存，避免填空题输入到一半（如「-」）时被校验拦下导致输入框回退。
const drafts = ref<Record<string, string>>({});
const textAnswer = computed({
  get: () => {
    const current = active.value;
    if (!current) return '';
    const draft = drafts.value[current.id];
    if (draft !== undefined) return draft;
    const saved = answers.value[current.id];
    if (!saved) return '';
    if (saved.kind === 'text') return saved.content;
    if (saved.kind === 'numeric') return saved.value;
    return '';
  },
  set: (value: string) => {
    const current = active.value;
    if (!current || busy.value || remaining.value <= 0) return;
    drafts.value = { ...drafts.value, [current.id]: value };
    const built = answerOf(current.kind, [], value);
    if (!built.answer) return;
    answers.value = { ...answers.value, [current.id]: built.answer };
    saveQueue.schedule(current.id, built.answer);
  },
});

async function submit() {
  if (!session.value || busy.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    await saveQueue.flush();
    const receipt = await execute(
      'op061',
      { path: { id: session.value.id }, body: { version: session.value.version } },
      { key: uid() },
    );
    submitted = true;
    track(
      'exam_session',
      {
        phase: 'submit',
        answeredRatio: totalQuestions.value > 0 ? answeredCount.value / totalQuestions.value : 0,
        remainingSec: Math.max(0, remaining.value),
        questionCount: totalQuestions.value,
      },
      { source: 'exams', itemType: 'exam', attemptId: session.value.id },
    );
    if (receipt && typeof receipt === 'object' && 'scoringStatus' in receipt) {
      result.value = receipt as unknown as ExamResult;
    }
    if (clock) clearInterval(clock);
    await pollResult();
  } catch (error) {
    if (error instanceof ApiError && error.status === 409) {
      // 服务端定时任务已按截止时间关闭本次考试，这里只等结果，不再重复交卷。
      if (clock) clearInterval(clock);
      if (!result.value) result.value = { scoringStatus: 'queued' } as unknown as ExamResult;
      await pollResult();
    } else {
      errorText.value = message(error, '交卷失败，请稍后重试');
    }
  } finally {
    busy.value = false;
  }
}

async function pollResult() {
  if (!session.value) return;
  for (let i = 0; i < 15; i += 1) {
    try {
      const current = await execute('op062', { path: { id: session.value.id } });
      result.value = current;
      if (
        ['completed', 'pending_self_assessment', 'failed', 'failed_retryable'].includes(
          current.scoringStatus,
        )
      )
        break;
    } catch {
      // 结果快照尚未生成，继续等待下一次轮询。
    }
    await new Promise((resolve) => setTimeout(resolve, 1500));
  }
  if (result.value?.scoringStatus === 'completed') await loadRanking();
}

async function loadRanking() {
  if (!session.value) return;
  try {
    ranking.value = await execute('op063', {
      path: { id: session.value.id },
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
  drafts.value = {};
  activeId.value = '';
  notice.value = '';
  timeUp.value = false;
  autoSubmitAttempts = 0;
  void search();
}

onMounted(search);
onBeforeUnmount(() => {
  // 未交卷离开页面记一次 leave，供模考逃避率统计。
  if (session.value && !submitted)
    track(
      'exam_session',
      {
        phase: 'leave',
        answeredRatio: totalQuestions.value > 0 ? answeredCount.value / totalQuestions.value : 0,
        remainingSec: Math.max(0, remaining.value),
        questionCount: totalQuestions.value,
      },
      { source: 'exams', itemType: 'exam', attemptId: session.value.id },
    );
  saveQueue.cancel();
  saveController.abort();
  if (clock) clearInterval(clock);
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
              <label class="field">
                <span>试卷类型</span>
                <select v-model="examType">
                  <option v-for="t in PAPER_TYPES" :key="t" :value="t">{{ t }}</option>
                </select>
              </label>
              <label class="field field-narrow">
                <span>年份（可选）</span>
                <input v-model="yearText" inputmode="numeric" placeholder="2026" />
              </label>
              <button class="btn" :disabled="busy" @click="search">查询试卷</button>
            </div>
            <p v-if="errorText" class="dash-error">{{ errorText }}</p>
            <div v-if="!papers.length" class="dash-empty">
              <h3>没有匹配的试卷</h3>
              <p>换一个科目或试卷类型再试；试卷由服务端按版本发布。</p>
            </div>
            <div v-else class="dash-list">
              <div v-for="paper in papers" :key="paper.id" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ paper.title }}</div>
                  <div class="dash-row-meta">
                    {{ paper.subject }} · {{ paper.examType }} · {{ paper.year }} ·
                    {{ paper.questionCount }} 题 · {{ paper.durationMinutes }} 分钟 · 满分
                    {{ paper.maxScore }}
                  </div>
                </div>
                <button
                  class="btn secondary dash-row-btn"
                  :disabled="busy"
                  @click="startGuard.trigger(paper)"
                >
                  开始模考
                </button>
              </div>
            </div>
          </section>
        </template>

        <template v-else-if="stage === 'taking' && active">
          <section class="card">
            <div class="card-heading">
              <h2>第 {{ currentIndex + 1 }} / {{ totalQuestions }} 题</h2>
              <span class="muted small"
                >{{ KIND_LABEL[active.kind] }} · {{ active.maxScore }} 分</span
              >
            </div>
            <p class="question-head">{{ active.stem }}</p>
            <div v-if="isChoice(active.kind)" class="dash-list">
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
            <div v-else class="q-text">
              <input
                v-if="active.kind === 'numeric'"
                v-model="textAnswer"
                class="q-input"
                type="text"
                inputmode="decimal"
                placeholder="填写数值答案"
              />
              <textarea
                v-else
                v-model="textAnswer"
                class="q-input"
                rows="7"
                maxlength="10000"
                placeholder="填写你的解答，交卷后按参考答案评分"
              ></textarea>
            </div>
            <div class="dash-toolbar">
              <button class="btn secondary" :disabled="!canGo(-1)" @click="go(-1)">上一题</button>
              <button v-if="canGo(1)" class="btn secondary" @click="go(1)">下一题</button>
              <button v-else class="btn" :disabled="busy" @click="submitGuard.trigger()">
                {{ busy ? '交卷中…' : '交卷并评分' }}
              </button>
              <span class="muted small">{{ notice }}</span>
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
            <p v-if="timeUp" class="dash-notice">考试时间到，已自动交卷，等待评分结果。</p>
          </section>
        </template>

        <template v-else>
          <section class="card">
            <div class="card-heading">
              <h2>本次成绩</h2>
              <span class="muted small">{{ result?.rubricVersion }}</span>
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
                  <span>主观题自评</span><b>{{ result?.subjectiveEstimate ?? '—' }}</b>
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
            <div v-if="pendingDims.length" class="dash-notice">
              <b>还有 {{ pendingDims.length }} 道主观题等你自评</b>
              <p class="muted small">
                对照参考作答自己判正误并给分；不提交直接离开＝跳过，该题不计分。
              </p>
              <div
                v-for="dim in pendingDims"
                :key="dim.questionVersionId ?? dim.name"
                class="self-assess-item"
              >
                <p class="question-stem">
                  {{
                    session?.questions.find((q) => q.id === dim.questionId)?.stem ?? dim.name
                  }}
                </p>
                <p class="muted small">你的作答：{{ myExamAnswer(dim.questionId) || '未作答' }}</p>
                <p>参考作答：{{ answerTextOf(dim.correctAnswer) }}</p>
                <p class="muted small">{{ dim.explanation?.summary }}</p>
                <SelfAssessmentCard
                  :max-score="dim.maxScore"
                  :busy="assessingId === dim.questionVersionId"
                  @submit="(value) => submitSelf(dim, value)"
                />
              </div>
            </div>

            <div v-if="result?.dimensions.length" class="dash-list">
              <div v-for="dim in result.dimensions" :key="dim.name" class="dash-row">
                <div class="dash-row-main">
                  <div class="dash-row-title">{{ dim.name }}</div>
                  <div class="dash-row-meta">{{ dim.feedback }}</div>
                </div>
                <span class="dash-row-col">
                  {{ dim.score === null ? '待自评' : `${dim.score}/${dim.maxScore}` }}
                </span>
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
          <button class="btn block" :disabled="busy" @click="submitGuard.trigger()">
            交卷并评分
          </button>
          <p class="muted small">交卷后不再允许修改答案。</p>
        </section>

        <section v-if="stage === 'list'" class="card rail-card">
          <div class="card-heading"><h2>考前提醒</h2></div>
          <ul class="rail-notes">
            <li>开考后计时按服务端时间校准。</li>
            <li>每选一次自动保存，断网重进可恢复。</li>
            <li>交卷后客观题即时判分。</li>
          </ul>
        </section>

        <section v-if="stage === 'done'" class="card rail-card">
          <div class="card-heading"><h2>薄弱项</h2></div>
          <p v-if="!result?.weakSubjectIds.length" class="muted small">
            本次没有识别到明显薄弱科目。
          </p>
          <ul v-else class="rail-notes">
            <li v-for="id in result?.weakSubjectIds" :key="id">{{ id }}</li>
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
.dash-row-col {
  min-width: 64px;
  text-align: right;
  font-variant-numeric: tabular-nums;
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
.q-text {
  margin-top: 4px;
}
.q-input {
  width: 100%;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.7;
  color: #2f2c27;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  resize: vertical;
}
.q-input:focus {
  outline: none;
  border-color: var(--c-accent-ring);
  background: #f8faff;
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
