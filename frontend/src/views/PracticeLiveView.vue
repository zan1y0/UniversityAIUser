<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import RecommendationPanel from '../components/RecommendationPanel.vue';
import SelfAssessmentCard from '../components/SelfAssessmentCard.vue';
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { track, usePageDwell } from '../composables/useBehaviorTracker';
import { useCatalogStore } from '../stores/catalog';
import { PUBLIC_SUBJECTS, resolveSubjectTree } from '../domain/live-subjects';
import { KIND_LABEL, answerOf, isChoice, textOf } from '../domain/answer-input';
import type { PracticeAttempt, PracticeSession, Question, WrongItem } from '../api/generated';

const catalog = useCatalogStore();
const route = useRoute();

const type = ref<'daily' | 'weekly' | 'special'>('daily');
const difficulty = ref<'easy' | 'medium' | 'hard'>('medium');
const subjectId = ref('');
const knowledgeId = ref('');
const trees = ref<Record<string, Array<{ id: string; name: string; depth: number }>>>({});
const treesLoaded = ref(false);
const session = ref<PracticeSession | null>(null);
const index = ref(0);
const picked = ref<string[]>([]);
const answerText = ref('');
const attempts = ref<Record<string, PracticeAttempt>>({});
const wrongItems = ref<WrongItem[]>([]);
const busy = ref(false);
const loadingSubjects = ref(false);
const errorText = ref('');
const activeRecommendationId = ref('');
const attemptIds = ref<Record<string, string>>({});
const viewedQuestionIds = ref<Record<string, boolean>>({});
const detailsOpen = ref(false);
const assessing = ref(false);
const answerStartedAt = ref(Date.now());
usePageDwell('practice');

const subjects = computed(() => catalog.options('subjectId'));
const knowledgePoints = computed(() =>
  (trees.value[subjectId.value] || []).filter((n) => n.depth > 0),
);
const question = computed<Question | null>(() => session.value?.questions[index.value] ?? null);
const attempt = computed(() => (question.value ? attempts.value[question.value.id] : undefined));
const answered = computed(() => Object.keys(attempts.value).length);
const total = computed(() => session.value?.questions.length ?? 0);
const correctCount = computed(() => Object.values(attempts.value).filter((a) => a.correct).length);

const difficultyText = { easy: '简单', medium: '中等', hard: '较难' } as const;

function defaultKnowledge(): string {
  const list = knowledgePoints.value;
  if (!list.length) return '';
  const max = Math.max(...list.map((n) => n.depth));
  return list.find((n) => n.depth === max)?.id ?? list[0]!.id;
}

function uid(): string {
  return crypto.randomUUID();
}

async function loadWrongItems() {
  try {
    const page = await execute('op046', { query: { page: 1, pageSize: 5 } });
    wrongItems.value = page.items;
  } catch {
    wrongItems.value = [];
  }
}

async function loadSubjects() {
  // 学科下拉可能已被其它页面写进全局目录缓存，但知识树只在本页持有，必须单独加载。
  if (!treesLoaded.value) {
    loadingSubjects.value = true;
    await Promise.all(
      PUBLIC_SUBJECTS.map(async (item) => {
        try {
          const tree = await resolveSubjectTree(item.key);
          catalog.add(
            'subjectId',
            tree.subjectId,
            item.label,
            tree as unknown as Record<string, unknown>,
          );
          trees.value[tree.subjectId] = tree.nodes.map((n) => ({
            id: n.id,
            name: n.name,
            depth: n.depth,
          }));
        } catch {
          // 单科加载失败不影响其它科目
        }
      }),
    );
    treesLoaded.value = true;
    loadingSubjects.value = false;
  }
  if (!subjectId.value) subjectId.value = String(subjects.value[0]?.value ?? '');
  if (!knowledgeId.value) knowledgeId.value = defaultKnowledge();
}

async function start() {
  if (!subjectId.value) {
    errorText.value = '请先从学科列表里选择学科（可在公共课学习页加载后回来）。';
    return;
  }
  if (type.value === 'special' && !knowledgeId.value) {
    errorText.value = '专项训练需要先选择知识点，可在公共课学习页加载知识体系后重试。';
    return;
  }
  busy.value = true;
  errorText.value = '';
  try {
    session.value = await execute(
      'op043',
      {
        body: {
          type: type.value,
          subjectId: subjectId.value,
          knowledgeId: type.value === 'special' ? knowledgeId.value : null,
          difficulty: difficulty.value,
        },
      },
      { key: uid() },
    );
    index.value = 0;
    picked.value = [];
    answerText.value = '';
    attempts.value = {};
    attemptIds.value = {};
    activeRecommendationId.value = '';
    answerStartedAt.value = Date.now();
    detailsOpen.value = false;
    track(
      'practice_start',
      { practiceType: type.value, difficulty: difficulty.value },
      {
        source: 'practice',
        subjectId: subjectId.value,
        knowledgeId: knowledgeId.value || undefined,
      },
    );
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '创建练习失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

function toggleOption(id: string) {
  if (attempt.value) return;
  if (question.value?.kind === 'multipleChoice') {
    picked.value = picked.value.includes(id)
      ? picked.value.filter((x) => x !== id)
      : [...picked.value, id];
  } else {
    picked.value = [id];
  }
}

async function submit() {
  if (!question.value || !session.value) return;
  const q = question.value;
  const built = answerOf(q.kind, picked.value, answerText.value);
  if (!built.answer) {
    errorText.value = built.warning || '请先作答';
    return;
  }
  const answer = built.answer;
  busy.value = true;
  errorText.value = '';
  try {
    // 同一次提交失败重试时复用同一个 attemptId，后端据此幂等。
    const requestId = (attemptIds.value[q.id] ??= uid());
    const durationMs = Math.min(86400000, Math.max(0, Date.now() - answerStartedAt.value));
    const viewedExplanation = !!viewedQuestionIds.value[q.versionId];
    const result = await execute(
      'op045',
      {
        path: { id: session.value.id },
        body: {
          questionVersionId: q.versionId,
          answer,
          requestId,
          attemptId: requestId,
          durationMs,
          viewedExplanation,
          ...(activeRecommendationId.value
            ? { recommendationId: activeRecommendationId.value }
            : {}),
        },
      },
      { key: requestId },
    );
    attempts.value = { ...attempts.value, [q.id]: result };
    // 作答事件是正确率、平均用时和作答频次的口径来源，必须在服务端判定后上报。
    track(
      'answer_submit',
      { correct: result.correct === null ? undefined : !!result.correct, elapsedMs: durationMs, kind: q.kind },
      {
        source: 'practice',
        itemId: q.id,
        itemType: 'question',
        subjectId: q.subjectId,
        knowledgeId: q.knowledgeId,
        recommendationId: activeRecommendationId.value || undefined,
        attemptId: requestId,
        kind: q.kind,
        difficulty: q.difficulty,
      },
    );
    if (result.correct === false) void loadWrongItems();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '提交失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

/** 提交主观题自评：由学生自己判正误并填分，服务端据此决定是否进错题本。 */
async function submitSelf(payload: { correct: boolean; score: number }) {
  const q = question.value;
  const a = attempt.value;
  if (!q || !a) return;
  assessing.value = true;
  errorText.value = '';
  const key = uid();
  try {
    const result = await execute(
      'op146',
      {
        path: { id: a.id },
        body: { correct: payload.correct, score: payload.score, requestId: key },
      },
      { key },
    );
    attempts.value = { ...attempts.value, [q.id]: result };
    if (result.correct === false) void loadWrongItems();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '自评提交失败，请稍后重试';
  } finally {
    assessing.value = false;
  }
}

function next() {
  if (!session.value) return;
  if (index.value < session.value.questions.length - 1) index.value += 1;
  picked.value = [];
  answerText.value = '';
  detailsOpen.value = false;
  answerStartedAt.value = Date.now();
}

function prev() {
  if (index.value > 0) index.value -= 1;
  picked.value = [];
  answerText.value = '';
  detailsOpen.value = false;
  answerStartedAt.value = Date.now();
}

function viewExplanation() {
  detailsOpen.value = true;
  const q = question.value;
  if (!q) return;
  viewedQuestionIds.value = { ...viewedQuestionIds.value, [q.versionId]: true };
  track(
    'explanation_view',
    { from: 'practice' },
    {
      source: 'practice',
      itemId: q.id,
      itemType: 'question',
      subjectId: q.subjectId,
      knowledgeId: q.knowledgeId,
      kind: q.kind,
      difficulty: q.difficulty,
    },
  );
}

function startRecommended(nextSession: PracticeSession) {
  session.value = nextSession;
  index.value = 0;
  picked.value = [];
  answerText.value = '';
  attempts.value = {};
  attemptIds.value = {};
  detailsOpen.value = false;
  answerStartedAt.value = Date.now();
  activeRecommendationId.value =
    (nextSession as PracticeSession & { recommendationId?: string }).recommendationId || '';
  track(
    'practice_start',
    { practiceType: 'recommendation', difficulty: nextSession.difficulty },
    {
      source: 'recommendation',
      recommendationId: activeRecommendationId.value || undefined,
      subjectId: nextSession.subjectId,
      knowledgeId: nextSession.knowledgeId || undefined,
    },
  );
}

watch(subjectId, () => {
  knowledgeId.value = defaultKnowledge();
});

onMounted(() => {
  const fromQuery = route.query.subjectId;
  if (typeof fromQuery === 'string' && fromQuery) subjectId.value = fromQuery;
  void loadSubjects();
  void loadWrongItems();
});
</script>

<template>
  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '刷题练习' },
      { id: 'secondary', label: '错题本与练习建议' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>开始练习</h2>
            <span class="muted small">{{ session ? '练习中' : '未开始' }}</span>
          </div>
          <div class="dash-toolbar">
            <label class="field">
              <span>练习类型</span>
              <select v-model="type">
                <option value="daily">每日一练</option>
                <option value="weekly">周测</option>
                <option value="special">专项训练</option>
              </select>
            </label>
            <label class="field">
              <span>学科</span>
              <select v-model="subjectId">
                <option value="">请选择学科</option>
                <option v-for="s in subjects" :key="s.value" :value="s.value">
                  {{ s.text }}
                </option>
              </select>
            </label>
            <label v-if="type === 'special'" class="field">
              <span>知识点</span>
              <select v-model="knowledgeId">
                <option value="">请选择知识点</option>
                <option v-for="k in knowledgePoints" :key="k.id" :value="k.id">
                  {{ k.name }}
                </option>
              </select>
            </label>
            <label class="field">
              <span>难度</span>
              <select v-model="difficulty">
                <option value="easy">简单</option>
                <option value="medium">中等</option>
                <option value="hard">较难</option>
              </select>
            </label>
            <button class="btn" :disabled="busy" @click="start">
              {{ busy ? '处理中…' : session ? '重新生成' : '生成练习' }}
            </button>
          </div>
          <p v-if="!subjects.length" class="dash-notice">
            {{ loadingSubjects ? '正在加载可选学科…' : '暂时没有可选学科，稍后重试或刷新页面。' }}
          </p>
          <p v-else class="dash-notice">答错的题会自动记进错题本，方便之后集中复习。</p>
          <p v-if="type === 'special' && !loadingSubjects && !knowledgePoints.length" class="dash-notice">
            {{ loadingSubjects ? '正在加载知识点…' : '当前学科还没有可用知识点，可先到公共课学习页加载知识体系。' }}
          </p>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
        </section>

        <section class="card">
          <div class="card-heading">
            <h2>{{ session ? '题目' : '练习预览' }}</h2>
            <span class="muted small">
              {{ session ? `${index + 1} / ${total}` : '生成练习后开始作答' }}
            </span>
          </div>

          <div v-if="!session" class="dash-empty">
            <h3>还没有生成练习</h3>
            <p>选择学科与难度，点「生成练习」，题目会按难度从题库抽取。</p>
          </div>

          <template v-else-if="question">
            <div class="question-head">
              <span class="tag">{{ KIND_LABEL[question.kind] }}</span>
              <span class="tag">{{ difficultyText[question.difficulty] }}</span>
              <span class="muted small">满分 {{ question.maxScore }}</span>
            </div>
            <p class="question-stem">{{ question.stem }}</p>
            <div v-if="isChoice(question.kind)" class="q-options">
              <button
                v-for="option in question.options"
                :key="option.id"
                class="q-option"
                :class="{
                  picked: picked.includes(option.id),
                  right:
                    attempt?.correct &&
                    attempt.correctAnswer.kind === 'singleChoice' &&
                    attempt.correctAnswer.optionId === option.id,
                  wrong: attempt && !attempt.correct && picked.includes(option.id),
                }"
                :disabled="!!attempt"
                @click="toggleOption(option.id)"
              >
                <span class="q-key">{{ option.text }}</span>
                <span
                  v-if="
                    attempt &&
                    attempt.correctAnswer.kind === 'singleChoice' &&
                    attempt.correctAnswer.optionId === option.id
                  "
                  class="q-badge"
                  >正确答案</span
                >
                <span
                  v-else-if="attempt && !attempt.correct && picked.includes(option.id)"
                  class="q-badge is-bad"
                  >你的选择</span
                >
              </button>
            </div>

            <div v-else class="q-text">
              <input
                v-if="question.kind === 'numeric'"
                v-model="answerText"
                class="q-input"
                type="text"
                inputmode="decimal"
                placeholder="填写数值答案"
                :disabled="!!attempt"
              />
              <textarea
                v-else
                v-model="answerText"
                class="q-input"
                rows="6"
                maxlength="10000"
                placeholder="写出你的解答过程和最终结论"
                :disabled="!!attempt"
              ></textarea>
            </div>

            <div v-if="attempt && attempt.correct === null" class="dash-notice">
              <b>主观题已提交，等你自评</b>
              <p>你的作答：{{ textOf(attempt.answer) }}</p>
              <p>参考答案：{{ textOf(attempt.correctAnswer) }}</p>
              <p>{{ attempt.explanation.summary }}</p>
              <ul v-if="attempt.explanation.steps.length" class="rail-notes">
                <li v-for="(step, i) in attempt.explanation.steps" :key="i">{{ step }}</li>
              </ul>
              <SelfAssessmentCard
                :max-score="attempt.maxScore"
                :busy="assessing"
                @submit="submitSelf"
              />
            </div>

            <div
              v-else-if="attempt"
              class="dash-notice"
              :class="attempt.correct ? 'is-right' : 'is-wrong'"
            >
              <b>{{ attempt.correct ? '回答正确' : '回答错误' }}</b>
              · 得分 {{ attempt.score }} / {{ attempt.maxScore }}
              <p v-if="!isChoice(question.kind)">你的作答：{{ textOf(attempt.answer) }}</p>
              <p v-if="!isChoice(question.kind)">参考答案：{{ textOf(attempt.correctAnswer) }}</p>
              <p>{{ attempt.explanation.summary }}</p>
              <button
                v-if="!detailsOpen && attempt.explanation.steps.length"
                class="btn secondary small"
                @click="viewExplanation"
              >
                查看解析
              </button>
              <ul v-if="detailsOpen && attempt.explanation.steps.length" class="rail-notes">
                <li v-for="(step, i) in attempt.explanation.steps" :key="i">{{ step }}</li>
              </ul>
            </div>

            <div class="question-actions">
              <button class="btn secondary" :disabled="index === 0" @click="prev">上一题</button>
              <button v-if="!attempt" class="btn" :disabled="busy" @click="submit">
                {{ busy ? '提交中…' : '提交答案' }}
              </button>
              <button v-else class="btn" :disabled="index >= total - 1" @click="next">
                下一题
              </button>
            </div>
          </template>
        </section>

        <RecommendationPanel
          v-if="subjectId"
          :subject-id="subjectId"
          :knowledge-id="question?.knowledgeId || (type === 'special' ? knowledgeId : undefined)"
          :kind="question?.kind"
          :attempt-id="attempt?.id"
          source="practice"
          @start="startRecommended"
        /></div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>练习概览</h2></div>
          <ul class="rail-stats">
            <li>
              <span>本轮题目</span><b>{{ total || '—' }}</b>
            </li>
            <li>
              <span>已作答</span><b>{{ answered }}</b>
            </li>
            <li>
              <span>正确</span><b>{{ correctCount }}</b>
            </li>
            <li>
              <span>错题本</span><b>{{ wrongItems.length }}</b>
            </li>
          </ul>
          <p class="muted small">
            {{ answered === 0 ? '还没有作答记录。' : `已完成 ${answered} / ${total} 题。` }}
          </p>
        </section>

        <section class="card rail-card">
          <div class="card-heading">
            <h2>错题本</h2>
            <span class="muted small">最近 5 条</span>
          </div>
          <p v-if="!wrongItems.length" class="muted small">还没有错题，先做一组练习吧。</p>
          <div v-else class="rail-list">
            <div v-for="item in wrongItems" :key="item.id" class="rail-item">
              <div>
                <b>{{ item.question.stem.slice(0, 18) }}…</b>
                <span
                  >作答 {{ item.attemptCount }} 次 · {{ item.mastered ? '已掌握' : '待复习' }}</span
                >
              </div>
            </div>
          </div>
          <RouterLink to="/wrong-book" class="btn secondary block">去错题本复习</RouterLink>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>让练习更有效</h2></div>
          <ul class="rail-notes">
            <li>先做每日一练，再用专项训练补薄弱知识点。</li>
            <li>错题按最近作答时间排列，优先复习反复错的。</li>
            <li>看不懂解析时，可以在 AI 答疑里继续追问。</li>
          </ul>
          <RouterLink to="/qa" class="btn secondary block">去 AI 答疑</RouterLink>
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
.question-stem {
  margin: 10px 0 12px;
  font-size: 13.5px;
  line-height: 1.75;
  color: #1f1d19;
}
.q-options {
  display: flex;
  flex-direction: column;
  gap: 8px;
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
.q-input:disabled {
  color: #6b7280;
  background: #fafafa;
}
.q-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
  text-align: left;
  font-size: 12.5px;
  color: #2f2c27;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    background 0.15s ease;
}
.q-option:hover:not(:disabled) {
  border-color: var(--c-accent-ring);
  background: #f8faff;
}
.q-option:disabled {
  cursor: default;
}
.q-key {
  flex: 1;
}
.q-badge {
  flex: 0 0 auto;
  font-size: 10.5px;
  color: #48702b;
  background: #f0fdf4;
  border: 1px solid #dfd9d3;
  border-radius: 999px;
  padding: 1px 8px;
}
.q-badge.is-bad {
  color: #b91c1c;
  background: #fef2f2;
  border-color: #fecaca;
}
.q-option.picked {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
}
.q-option.right {
  border-color: #dfd9d3;
  background: #f0fdf4;
}
.q-option.wrong {
  border-color: #fecaca;
  background: #fef2f2;
}
.dash-notice.is-right {
  border-color: #dfd9d3;
  background: #f0fdf4;
  color: #48702b;
}
.dash-notice.is-wrong {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}
.question-actions {
  display: flex;
  gap: 10px;
  margin-top: 14px;
}
</style>
