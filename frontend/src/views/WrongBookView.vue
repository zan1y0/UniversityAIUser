<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import RecommendationPanel from '../components/RecommendationPanel.vue';
import SelfAssessmentCard from '../components/SelfAssessmentCard.vue';
import { computed, nextTick, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { track, trackExposure, usePageDwell } from '../composables/useBehaviorTracker';
import { KIND_LABEL, answerOf, isChoice } from '../domain/answer-input';
import type { PracticeAttempt, PracticeSession, Question, WrongItem } from '../api/generated';

const route = useRoute();

const tab = ref<'pending' | 'all'>('pending');
const source = ref<'' | 'required' | 'professional'>('');
const keyword = ref('');
const items = ref<WrongItem[]>([]);
const loading = ref(false);
const busyId = ref('');
const errorText = ref('');
const notice = ref('');

const mode = ref<'list' | 'quiz'>('list');
const session = ref<PracticeSession | null>(null);
const currentItem = ref<WrongItem | null>(null);
const index = ref(0);
const picked = ref<string[]>([]);
const answerText = ref('');
const attempt = ref<PracticeAttempt | null>(null);
const submitting = ref(false);
const listRef = ref<HTMLElement | null>(null);
const activeRecommendationId = ref('');
const attemptIds = ref<Record<string, string>>({});
const viewedQuestionIds = ref<Record<string, boolean>>({});
const detailsOpen = ref(false);
const assessing = ref(false);
const answerStartedAt = ref(Date.now());
usePageDwell('wrong-book');

const question = computed<Question | null>(() => session.value?.questions[index.value] ?? null);
const total = computed(() => session.value?.questions.length ?? 0);
const pendingCount = computed(() => items.value.filter((x) => x.status === 'pending').length);
const doneCount = computed(() => items.value.filter((x) => x.status === 'mastered').length);

const myAnswerText = computed(() => {
  if (!attempt.value) return '—';
  const answer = attempt.value.answer;
  if (answer.kind === 'multipleChoice') return answer.optionIds.map(optionText).join('、');
  if (answer.kind === 'singleChoice') return optionText(answer.optionId);
  if (answer.kind === 'numeric') return answer.value;
  return answer.content;
});
const correctText = computed(() => {
  const answer = attempt.value?.correctAnswer;
  if (!answer) return '—';
  if (answer.kind === 'multipleChoice') return answer.optionIds.map(optionText).join('、');
  if (answer.kind === 'singleChoice') return optionText(answer.optionId);
  if (answer.kind === 'numeric') return answer.value;
  return answer.content;
});

function uid(): string {
  return crypto.randomUUID();
}

function optionText(id: string): string {
  return question.value?.options.find((o) => o.id === id)?.text ?? id;
}

function stemOf(item: WrongItem): string {
  const text = item.question.stem.replace(/^【[^】]*】/, '');
  return text.length > 48 ? `${text.slice(0, 48)}…` : text;
}

function sourceText(value: string): string {
  return value === 'professional' ? '专业课' : '必修课';
}

function fmt(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

async function load() {
  loading.value = true;
  errorText.value = '';
  try {
    const page = await execute('op046', {
      query: {
        page: 1,
        pageSize: 50,
        status: tab.value === 'pending' ? 'pending' : 'all',
        ...(source.value ? { source: source.value } : {}),
        ...(keyword.value.trim() ? { courseName: keyword.value.trim() } : {}),
      },
    });
    items.value = page.items;
    await nextTick();
    if (listRef.value && page.items.length) {
      trackExposure(listRef.value, {
        source: 'wrong-book',
        itemType: 'wrong_item_list',
        props: { count: page.items.length },
      });
    }
  } catch (error) {
    items.value = [];
    errorText.value = error instanceof ApiError ? error.message : '加载错题本失败，请稍后重试';
  } finally {
    loading.value = false;
  }
}

function switchTab(next: 'pending' | 'all') {
  tab.value = next;
  notice.value = '';
  void load();
}

async function retry(item: WrongItem) {
  busyId.value = item.id;
  errorText.value = '';
  try {
    const created = await execute('op143', { path: { id: item.id } }, { key: uid() });
    session.value = created;
    currentItem.value = item;
    index.value = 0;
    picked.value = [];
    answerText.value = '';
    attempt.value = null;
    attemptIds.value = {};
    activeRecommendationId.value = '';
    detailsOpen.value = false;
    answerStartedAt.value = Date.now();
    notice.value = '';
    mode.value = 'quiz';
    track(
      'wrong_review',
      { attemptCount: item.attemptCount },
      {
        source: 'wrong-book',
        itemId: item.question.id,
        itemType: 'question',
        subjectId: item.subjectId,
        knowledgeId: item.knowledgeId,
        kind: item.question.kind,
        difficulty: item.question.difficulty,
      },
    );
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '创建重练失败，请稍后重试';
  } finally {
    busyId.value = '';
  }
}

async function remove(item: WrongItem) {
  if (busyId.value) return;
  busyId.value = item.id;
  errorText.value = '';
  try {
    await execute('op142', { path: { id: item.id } }, { key: uid() });
    items.value = items.value.filter((x) => x.id !== item.id);
    notice.value = '已移出错题本，原始作答记录与成绩仍保留。';
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '移出失败，请稍后重试';
  } finally {
    busyId.value = '';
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
  const current = question.value;
  const built = answerOf(current.kind, picked.value, answerText.value);
  if (!built.answer) {
    errorText.value = built.warning || '请先作答';
    return;
  }
  const answer = built.answer;
  submitting.value = true;
  errorText.value = '';
  const key = (attemptIds.value[current.id] ??= uid());
  const durationMs = Math.min(86400000, Math.max(0, Date.now() - answerStartedAt.value));
  try {
    attempt.value = await execute(
      'op045',
      {
        path: { id: session.value.id },
        body: {
          questionVersionId: current.versionId,
          answer,
          requestId: key,
          attemptId: key,
          durationMs,
          viewedExplanation: !!viewedQuestionIds.value[current.versionId],
          ...(activeRecommendationId.value
            ? { recommendationId: activeRecommendationId.value }
            : {}),
        },
      },
      { key },
    );
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '提交失败，请稍后重试';
  } finally {
    submitting.value = false;
  }
}

/**
 * 提交主观题自评：学生对照参考答案自己判正误并填分，答错才会进错题本。
 */
async function submitSelf(payload: { correct: boolean; score: number }) {
  if (!question.value || !attempt.value) return;
  assessing.value = true;
  errorText.value = '';
  const key = uid();
  try {
    attempt.value = await execute(
      'op146',
      {
        path: { id: attempt.value.id },
        body: { correct: payload.correct, score: payload.score, requestId: key },
      },
      { key },
    );
    if (attempt.value.correct === false) void load();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '自评提交失败，请稍后重试';
  } finally {
    assessing.value = false;
  }
}

function viewExplanation() {
  detailsOpen.value = true;
  const q = question.value;
  if (!q) return;
  viewedQuestionIds.value = { ...viewedQuestionIds.value, [q.versionId]: true };
  track(
    'explanation_view',
    { from: 'wrong-book' },
    {
      source: 'wrong-book',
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
  currentItem.value = null;
  index.value = 0;
  picked.value = [];
  answerText.value = '';
  attempt.value = null;
  attemptIds.value = {};
  detailsOpen.value = false;
  answerStartedAt.value = Date.now();
  activeRecommendationId.value =
    (nextSession as PracticeSession & { recommendationId?: string }).recommendationId || '';
  mode.value = 'quiz';
  notice.value = '';
  track(
    'practice_start',
    { practiceType: 'recommendation' },
    {
      source: 'recommendation',
      recommendationId: activeRecommendationId.value || undefined,
      subjectId: nextSession.subjectId,
      knowledgeId: nextSession.knowledgeId || undefined,
    },
  );
}

async function nextPending() {
  errorText.value = '';
  try {
    const page = await execute('op046', {
      query: {
        page: 1,
        pageSize: 50,
        status: 'pending',
        ...(source.value ? { source: source.value } : {}),
        ...(keyword.value.trim() ? { courseName: keyword.value.trim() } : {}),
      },
    });
    const next = page.items.find((x) => x.question.id !== currentItem.value?.question.id);
    if (!next) {
      notice.value = '当前筛选下没有其他待复习题了。';
      await backToList();
      return;
    }
    await retry(next);
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '查找下一题失败，请稍后重试';
  }
}

async function backToList() {
  mode.value = 'list';
  session.value = null;
  currentItem.value = null;
  attempt.value = null;
  picked.value = [];
  answerText.value = '';
  await load();
}

onMounted(() => {
  if (route.query.tab === 'all') tab.value = 'all';
  void load();
});
</script>

<template>
  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '错题本' },
      { id: 'secondary', label: '复习提示' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section v-if="mode === 'list'" class="card">
          <div class="card-heading">
            <h2>错题本复习</h2>
            <span class="muted small">{{ loading ? '加载中…' : `共 ${items.length} 条` }}</span>
          </div>
          <div class="dash-toolbar">
            <div class="seg">
              <button
                class="seg-btn"
                :class="{ on: tab === 'pending' }"
                @click="switchTab('pending')"
              >
                待复习
              </button>
              <button class="seg-btn" :class="{ on: tab === 'all' }" @click="switchTab('all')">
                全部错题
              </button>
            </div>
            <label class="field">
              <span>课程类型</span>
              <select v-model="source" @change="load">
                <option value="">全部课程</option>
                <option value="required">必修课</option>
                <option value="professional">专业课</option>
              </select>
            </label>
            <label class="field">
              <span>课程名称</span>
              <input v-model="keyword" placeholder="如 数据结构" @keyup.enter="load" />
            </label>
            <button class="btn secondary" :disabled="loading" @click="load">筛选</button>
          </div>
          <p v-if="notice" class="dash-notice">{{ notice }}</p>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>

          <div v-if="!loading && !items.length" class="dash-empty">
            <h3>{{ tab === 'pending' ? '待复习里还没有错题' : '错题本还是空的' }}</h3>
            <p>在专业课或必修课练习中答错一道题，系统会自动收录到这里。</p>
            <RouterLink to="/practice" class="btn secondary">去刷题</RouterLink>
          </div>

          <ul v-else ref="listRef" class="wrong-list">
            <li v-for="item in items" :key="item.id" class="wrong-item">
              <div class="wrong-main">
                <p class="wrong-stem">{{ stemOf(item) }}</p>
                <div class="wrong-meta">
                  <span class="tag">{{ sourceText(item.source) }}</span>
                  <span class="tag">{{ item.courseName }}</span>
                  <span
                    class="status-badge"
                    :class="item.status === 'pending' ? 'is-pending' : 'is-done'"
                    >{{ item.status === 'pending' ? '待复习' : '已答对' }}</span
                  >
                  <span class="muted small">答错 {{ item.attemptCount }} 次</span>
                  <span class="muted small">最近 {{ fmt(item.lastAttemptAt) }}</span>
                </div>
              </div>
              <div class="wrong-actions">
                <button class="btn" :disabled="busyId === item.id" @click="retry(item)">
                  重新作答
                </button>
                <button class="btn secondary" :disabled="busyId === item.id" @click="remove(item)">
                  移出错题本
                </button>
              </div>
            </li>
          </ul>
        </section>

        <section v-else-if="question" class="card">
          <div class="card-heading">
            <h2>重新作答</h2>
            <span class="muted small">
              {{ currentItem?.courseName }} · {{ sourceText(currentItem?.source || 'required') }} ·
              {{ index + 1 }} / {{ total }}
            </span>
          </div>
          <div class="question-head">
            <span class="tag">{{ KIND_LABEL[question.kind] }}</span>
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
            <b>本题已提交，等你自评</b>
            <p>本次答案：{{ myAnswerText }}</p>
            <p>正确答案：{{ correctText }}</p>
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
            <p>本次答案：{{ myAnswerText }}</p>
            <p>正确答案：{{ correctText }}</p>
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

          <p v-if="errorText" class="dash-error">{{ errorText }}</p>

          <div class="question-actions">
            <button v-if="!attempt" class="btn" :disabled="submitting" @click="submit">
              {{ submitting ? '提交中…' : '提交答案' }}
            </button>
            <template v-else>
              <button class="btn" @click="nextPending">下一道待复习题</button>
              <button class="btn secondary" @click="backToList">返回错题本</button>
            </template>
          </div>
        </section>

        <RecommendationPanel
          v-if="mode === 'quiz' && question"
          :subject-id="question.subjectId"
          :knowledge-id="question.knowledgeId"
          :kind="question.kind"
          :attempt-id="attempt?.id"
          source="wrong-book"
          title="练习同类题"
          @start="startRecommended"
        /></div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>复习概览</h2></div>
          <ul class="rail-stats">
            <li>
              <span>当前列表</span><b>{{ items.length }}</b>
            </li>
            <li>
              <span>待复习</span><b>{{ pendingCount }}</b>
            </li>
            <li>
              <span>已答对</span><b>{{ doneCount }}</b>
            </li>
          </ul>
          <p class="muted small">
            {{ tab === 'pending' ? '当前只看待复习的题。' : '当前看全部错题，含已答对的题。' }}
          </p>
        </section>

        <section class="card rail-card">
          <div class="card-heading"><h2>复习建议</h2></div>
          <ul class="rail-notes">
            <li>列表按最近答错时间排序，反复错的排前面。</li>
            <li>重练答对后标记「已答对」，仍可在「全部错题」里重练。</li>
            <li>移出错题本不会删除原始作答记录与成绩，再次答错会自动回来。</li>
          </ul>
          <RouterLink to="/practice" class="btn secondary block">去刷题</RouterLink>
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
.seg {
  display: inline-flex;
  padding: 2px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #f9fafb;
}
.seg-btn {
  padding: 6px 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  font-size: 12.5px;
  color: #5b5853;
  cursor: pointer;
}
.seg-btn.on {
  background: #fff;
  color: #1f1d19;
  box-shadow: 0 1px 2px rgb(32 29 25 / 8%);
}
.wrong-list {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.wrong-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 12px 14px;
  border: 1px solid #f3f0ee;
  border-radius: 12px;
  background: #fff;
}
.wrong-main {
  min-width: 0;
  flex: 1;
}
.wrong-stem {
  margin: 0 0 6px;
  font-size: 13px;
  line-height: 1.6;
  color: #1f1d19;
}
.wrong-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.wrong-actions {
  display: flex;
  flex: 0 0 auto;
  gap: 8px;
}
.status-badge {
  font-size: 10.5px;
  border-radius: 999px;
  padding: 1px 8px;
  border: 1px solid;
}
.status-badge.is-pending {
  color: #b45309;
  background: #fffbeb;
  border-color: #fde68a;
}
.status-badge.is-done {
  color: #48702b;
  background: #f0fdf4;
  border-color: #dfd9d3;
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
