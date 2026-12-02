<script setup lang="ts">
import { useClickGuard } from '../composables/useClickGuard';
import { createDebouncedSaveQueue } from '../composables/debouncedSaveQueue';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useJobTask } from '../composables/useJobTask';
import { useCatalogStore } from '../stores/catalog';
import type {
  Answer,
  ExamResult,
  ExamSession,
  Paper,
  PaperPage,
  Question,
  Ranking,
} from '../api/generated';

const workspacePanel = ref('main');
const subjects = [
  { value: 'politics', label: '政治' },
  { value: 'english', label: '英语' },
  { value: 'math', label: '数学' },
] as const;
type Subject = (typeof subjects)[number]['value'];

const subject = ref<Subject>('politics');
const examType = ref('考研真题');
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
const lastExamId = ref('');
const resuming = ref(false);
const EXAM_KEY = 'kaoyan.exam.lastSession';
let clock = 0;
let offset = 0;

const catalog = useCatalogStore();
const snapshots = ref<string[]>([]);
const extraSnapshots = ref('');
const profileVersion = ref(catalog.profile?.version ?? 1);
const estimateFormError = ref('');
const {
  busy: estimateBusy,
  errorText: estimateError,
  notice: estimateNotice,
  result: estimate,
  run: runEstimate,
} = useJobTask('scoreEstimate');

const snapshotList = computed(() => {
  const manual = extraSnapshots.value
    .split(/[\s,，;；]+/)
    .map((id) => id.trim())
    .filter(Boolean);
  return Array.from(new Set([...snapshots.value, ...manual])).slice(0, 20);
});

async function estimateScore() {
  const ids = snapshotList.value;
  if (!ids.length) {
    estimateFormError.value = '先考一场拿到成绩快照，再把快照 ID 贴进来。';
    return;
  }
  estimateFormError.value = '';
  await runEstimate(
    'op064',
    { body: { scoreSnapshotIds: ids, profileVersion: Number(profileVersion.value) } },
    { doing: '正在按成绩快照估分…', done: '估分完成', fallback: '估分失败，请稍后重试' },
  );
}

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
  const fromServer = session.value?.answers.find((a) => a.questionId === questionId);
  if (fromServer?.answer) return { answer: fromServer.answer, version: fromServer.version };
  const local = answers.value[questionId];
  return local ? { answer: local, version: versions.value[questionId] ?? 0 } : null;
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

function applySession(created: ExamSession) {
  session.value = created;
  answers.value = {};
  versions.value = {};
  for (const saved of created.answers) {
    if (!saved.answer) continue;
    answers.value[saved.questionId] = saved.answer;
    versions.value[saved.questionId] = saved.version;
  }
  result.value = null;
  ranking.value = null;
  activeId.value = created.questions[0]?.id ?? '';
  offset = Date.now() - Date.parse(created.serverTime);
  tick();
  if (clock) clearInterval(clock);
  clock = window.setInterval(tick, 1000);
  lastExamId.value = created.id;
  localStorage.setItem(EXAM_KEY, created.id);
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
    applySession(created);
  } catch (error) {
    errorText.value = message(error, '开始模考失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function resumeExam() {
  if (!lastExamId.value) return;
  resuming.value = true;
  errorText.value = '';
  notice.value = '';
  try {
    const loaded = await execute('op059', { path: { id: lastExamId.value } });
    if (loaded.status === 'submitted') {
      notice.value = '这份模考已经交卷，直接重新选一份吧。';
      resumeExamId();
      return;
    }
    applySession(loaded);
    notice.value = '已恢复上次的模考与已存答案';
  } catch (error) {
    errorText.value = message(error, '上次模考无法恢复，请重新开始');
    resumeExamId();
  } finally {
    resuming.value = false;
  }
}

function resumeExamId() {
  localStorage.removeItem(EXAM_KEY);
  lastExamId.value = '';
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
    localStorage.removeItem(EXAM_KEY);
    lastExamId.value = '';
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
    if (current.scoringStatus === 'completed' || current.scoringStatus === 'failed') break;
    await new Promise((resolve) => setTimeout(resolve, 1500));
  }
  const snapshotId = result.value?.scoreSnapshotId;
  if (snapshotId && !snapshots.value.includes(snapshotId)) snapshots.value.push(snapshotId);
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
  activeId.value = '';
  notice.value = '';
  void search();
}

onMounted(() => {
  lastExamId.value = localStorage.getItem(EXAM_KEY) || '';
  void search();
});
onBeforeUnmount(() => {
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

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>{{ stage === 'list' ? '可选试卷' : '本卷题量' }}</span>
      <b
        >{{ stage === 'list' ? papers.length : totalQuestions
        }}<small v-if="stage !== 'list'">题</small></b
      >
      <em>{{ stage === 'list' ? '按科目与年份筛选' : '客观题自动评分' }}</em>
    </div>
    <div class="dash-kpi-item">
      <span>{{ stage === 'list' ? '卷面时长' : '已作答' }}</span>
      <b v-if="stage === 'list'">{{ papers[0]?.durationMinutes ?? '—' }}<small>分</small></b>
      <b v-else
        >{{ answeredCount }}<small>/{{ totalQuestions }}</small></b
      >
      <em>{{ stage === 'list' ? '同一版本可匿名排名' : '每选一次自动保存' }}</em>
    </div>
    <div class="dash-kpi-item">
      <span>{{
        stage === 'done' ? '本次得分' : stage === 'taking' ? '剩余时间' : '题量参考'
      }}</span>
      <b v-if="stage === 'done'"
        >{{ result?.totalScore ?? '—'
        }}<small v-if="result?.totalScore != null">/{{ result?.maxScore }}</small></b
      >
      <b v-else-if="stage === 'taking'">{{ clockText }}</b>
      <b v-else>{{ papers[0]?.questionCount ?? '—' }}<small v-if="stage === 'list'">题</small></b>
      <em>{{
        stage === 'done'
          ? '主观题按评分口径估算'
          : stage === 'taking'
            ? '倒计时结束自动交卷'
            : '题量参考'
      }}</em>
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
                <input v-model="examType" placeholder="例如：考研真题" />
              </label>
              <label class="field field-narrow">
                <span>年份（可选）</span>
                <input v-model="yearText" inputmode="numeric" placeholder="2026" />
              </label>
              <button class="btn" :disabled="busy" @click="search">查询试卷</button>
              <button
                v-if="lastExamId"
                class="btn secondary"
                :disabled="resuming || busy"
                @click="resumeExam"
              >
                {{ resuming ? '恢复中…' : '继续未交卷模考' }}
              </button>
            </div>
            <p v-if="notice" class="dash-notice">{{ notice }}</p>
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
          </section> </template
        ><template v-else-if="stage === 'taking' && active">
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
            <div class="dash-toolbar">
              <button class="btn secondary" :disabled="!canGo(-1)" @click="go(-1)">上一题</button>
              <button class="btn secondary" :disabled="!canGo(1)" @click="go(1)">下一题</button>
              <span class="muted small">{{ notice }}</span>
            </div>
            <p v-if="errorText" class="dash-error">{{ errorText }}</p>
          </section> </template
        ><template v-else-if="stage === 'scoring'">
          <section class="card">
            <div class="card-heading">
              <h2>正在评分</h2>
              <span class="muted small">异步评分</span>
            </div>
            <p class="dash-notice">客观题即时判分，主观题按评分口径估算，出分后这里会自动更新。</p>
          </section> </template
        ><template v-else>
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
          <section class="card">
            <div class="card-heading">
              <h2>考前估分</h2>
              <span class="muted small">{{ estimateNotice }}</span>
            </div>
            <p class="muted small">
              用这几次模考的成绩快照推算分数区间，再给一份冲刺安排；不替代任何官方信息。
            </p>
            <div v-if="snapshots.length" class="snap-list">
              <span v-for="id in snapshots" :key="id" class="tag">快照 {{ id.slice(0, 8) }}</span>
            </div>
            <label class="field">
              <span>补充成绩快照 ID（可选，换行或逗号分隔）</span>
              <textarea
                v-model="extraSnapshots"
                rows="2"
                placeholder="历史模考也会生成成绩快照"
              ></textarea>
            </label>
            <div class="dash-toolbar">
              <label class="field field-narrow">
                <span>档案版本</span>
                <input v-model.number="profileVersion" type="number" min="1" />
              </label>
              <button class="btn" :disabled="estimateBusy" @click="estimateScore">
                {{ estimateBusy ? '估算中…' : '估算分数区间' }}
              </button>
            </div>
            <p v-if="estimateFormError" class="dash-error">{{ estimateFormError }}</p>
            <p v-if="estimateError" class="dash-error">{{ estimateError }}</p>
          </section>

          <section v-if="estimate" class="card">
            <div class="card-heading">
              <h2>估分结果</h2>
              <span class="muted small">{{ estimate.methodVersion }}</span>
            </div>
            <div class="estimate-band">
              <b>{{ estimate.estimatedScore }}</b>
              <em>区间 {{ estimate.lowerBound }} — {{ estimate.upperBound }}</em>
            </div>
            <ol class="rail-steps">
              <li v-for="(step, index) in estimate.strategy" :key="index">
                <b>第 {{ index + 1 }} 步</b><span>{{ step }}</span>
              </li>
            </ol>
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
              @click="activeId = q.id"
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
  color: #1f2937;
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
  color: #6b7280;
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
.snap-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 6px 0 8px;
}
.estimate-band {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin: 6px 0 10px;
  padding: 12px 14px;
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-border);
  border-radius: 10px;
}
.estimate-band b {
  font-size: 26px;
  line-height: 1;
  color: var(--c-accent-ink);
}
.estimate-band em {
  font-size: 11.5px;
  font-style: normal;
  color: var(--c-accent);
}
</style>
