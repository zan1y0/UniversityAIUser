<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import {
  PUBLIC_SUBJECTS,
  resolveSubjectTree,
  subjectLabel,
  type PublicSubjectKey,
} from '../domain/live-subjects';
import type {
  Answer,
  KnowledgeTree,
  PracticeAttempt,
  PracticeSession,
  Question,
  WrongItem,
} from '../api/generated';

const route = useRoute();

const type = ref<'daily' | 'weekly' | 'special'>('daily');
const difficulty = ref<'easy' | 'medium' | 'hard'>('medium');
const subject = ref<PublicSubjectKey>('politics');
const selectedKnowledge = ref('');
const tree = ref<KnowledgeTree | null>(null);
const treeLoading = ref(false);
const session = ref<PracticeSession | null>(null);
const index = ref(0);
const picked = ref<string[]>([]);
const attempts = ref<Record<string, PracticeAttempt>>({});
const wrongItems = ref<WrongItem[]>([]);
const wrongTotal = ref(0);
const historyId = ref('');
const history = ref<PracticeAttempt[]>([]);
const historyLoading = ref(false);
const busy = ref(false);
const errorText = ref('');

const knowledgeOptions = computed(() => tree.value?.nodes ?? []);
const question = computed<Question | null>(() => session.value?.questions[index.value] ?? null);
const attempt = computed(() => (question.value ? attempts.value[question.value.id] : undefined));
const answered = computed(() => Object.keys(attempts.value).length);
const total = computed(() => session.value?.questions.length ?? 0);
const correctCount = computed(
  () => Object.values(attempts.value).filter((a) => a.correct).length,
);

const typeText = { daily: '每日一练', weekly: '周测', special: '专项训练' } as const;
const difficultyText = { easy: '简单', medium: '中等', hard: '较难' } as const;

function uid(): string {
  return crypto.randomUUID();
}

function message(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function correctOptionIds(value: PracticeAttempt | undefined): string[] {
  if (!value) return [];
  const answer = value.correctAnswer;
  if (answer.kind === 'singleChoice') return [answer.optionId];
  if (answer.kind === 'multipleChoice') return answer.optionIds;
  return [];
}

async function ensureTree(): Promise<KnowledgeTree> {
  if (tree.value) return tree.value;
  treeLoading.value = true;
  try {
    tree.value = await resolveSubjectTree(subject.value);
    return tree.value;
  } finally {
    treeLoading.value = false;
  }
}

async function loadTree(): Promise<void> {
  errorText.value = '';
  try {
    await ensureTree();
    if (!knowledgeOptions.value.some((node) => node.id === selectedKnowledge.value))
      selectedKnowledge.value = '';
  } catch (error) {
    tree.value = null;
    errorText.value = message(error, '学科知识体系读取失败，请稍后重试');
  }
}

async function loadWrongItems() {
  try {
    const page = await execute('op046', { query: { page: 1, pageSize: 5 } });
    wrongItems.value = page.items;
    wrongTotal.value = page.total;
  } catch {
    wrongItems.value = [];
    wrongTotal.value = 0;
  }
}

async function loadHistory(id: string) {
  historyId.value = id;
  history.value = [];
  historyLoading.value = true;
  try {
    const page = await execute('op047', {
      path: { id },
      query: { page: 1, pageSize: 5 },
    });
    history.value = page.items;
  } catch (error) {
    errorText.value = message(error, '错题历史读取失败');
  } finally {
    historyLoading.value = false;
  }
}

async function toggleHistory(item: WrongItem) {
  if (historyId.value === item.id) {
    historyId.value = '';
    history.value = [];
    return;
  }
  await loadHistory(item.id);
}

async function start() {
  busy.value = true;
  errorText.value = '';
  try {
    const loaded = await ensureTree();
    if (type.value === 'special' && !selectedKnowledge.value) {
      errorText.value = '专项训练需要先选择一个知识点。';
      return;
    }
    session.value = await execute(
      'op043',
      {
        body: {
          type: type.value,
          subjectId: loaded.subjectId,
          knowledgeId: selectedKnowledge.value || null,
          difficulty: difficulty.value,
        },
      },
      { key: uid() },
    );
    index.value = 0;
    picked.value = [];
    attempts.value = {};
    if (!session.value.questions.length) errorText.value = '这个条件下题库还没有可用题目。';
  } catch (error) {
    errorText.value = message(error, '创建练习失败，请稍后重试');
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
  if (!question.value || !session.value || !picked.value.length) return;
  busy.value = true;
  errorText.value = '';
  const q = question.value;
  const answer: Answer =
    q.kind === 'multipleChoice'
      ? { kind: 'multipleChoice', optionIds: picked.value }
      : { kind: 'singleChoice', optionId: picked.value[0]! };
  try {
    const attemptKey = uid();
    const result = await execute(
      'op045',
      { path: { id: session.value.id }, body: { questionVersionId: q.versionId, answer, requestId: attemptKey } },
      { key: attemptKey },
    );
    attempts.value = { ...attempts.value, [q.id]: result };
    if (!result.correct) {
      await loadWrongItems();
      if (historyId.value) await loadHistory(historyId.value);
    }
  } catch (error) {
    errorText.value = message(error, '提交失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

function next() {
  if (!session.value) return;
  if (index.value < session.value.questions.length - 1) index.value += 1;
  picked.value = [];
}

function prev() {
  if (index.value > 0) index.value -= 1;
  picked.value = [];
}

onMounted(() => {
  const fromQuery = route.query.subject;
  if (typeof fromQuery === 'string' && PUBLIC_SUBJECTS.some((s) => s.key === fromQuery))
    subject.value = fromQuery as PublicSubjectKey;
  const knowledge = route.query.knowledge;
  if (typeof knowledge === 'string' && knowledge) {
    selectedKnowledge.value = knowledge;
    type.value = 'special';
  }
  void loadTree();
  void loadWrongItems();
});
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>刷题与错题<span class="strip-sep">·</span>
      {{ subjectLabel(subject) }}<span class="strip-sep">·</span>{{ typeText[type] }}<span class="strip-sep">·</span>{{ difficultyText[difficulty] }}
    </div>
    <div class="strip-right">
      {{ session ? `第 ${index + 1} / ${total} 题` : `错题本 ${wrongTotal} 条` }}
    </div>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>本轮作答</span>
      <b>{{ answered }}<small>题</small></b>
      <em>提交后立即批改</em>
    </div>
    <div class="dash-kpi-item">
      <span>本轮正确</span>
      <b>{{ correctCount }}<small>题</small></b>
      <em>来自本人作答记录</em>
    </div>
    <div class="dash-kpi-item">
      <span>错题收录</span>
      <b>{{ wrongTotal }}<small>条</small></b>
      <em>答错自动进入错题本</em>
    </div>
  </div>

  <div class="dash-body">
    <div class="dash-main">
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
            <select v-model="subject" :disabled="treeLoading" @change="loadTree">
              <option v-for="s in PUBLIC_SUBJECTS" :key="s.key" :value="s.key">{{ s.label }}</option>
            </select>
          </label>
          <label class="field">
            <span>知识点（专项训练必选）</span>
            <select v-model="selectedKnowledge" :disabled="treeLoading">
              <option value="">全部知识点</option>
              <option v-for="node in knowledgeOptions" :key="node.id" :value="node.id">
                {{ node.depth > 0 ? `　${node.name}` : node.name }}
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
          <button class="btn" :disabled="busy || treeLoading" @click="start">
            {{ busy ? '处理中…' : session ? '重新生成' : '生成练习' }}
          </button>
        </div>
        <p v-if="treeLoading" class="dash-notice">正在读取学科知识体系…</p>
        <p v-else-if="!knowledgeOptions.length" class="dash-notice">
          这个学科暂时没有可用的知识点，换一个学科再试。
        </p>
        <p v-else class="dash-notice">
          题目、选项与批改结果全部来自接口；答错会写入错题本，并影响工作台的掌握度估计。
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
            <span class="tag">{{ question.kind === 'multipleChoice' ? '多选' : '单选' }}</span>
            <span class="tag">{{ difficultyText[question.difficulty] }}</span>
            <span class="muted small">满分 {{ question.maxScore }}</span>
          </div>
          <p class="question-stem">{{ question.stem }}</p>
          <div class="q-options">
            <button
              v-for="option in question.options"
              :key="option.id"
              class="q-option"
              :class="{
                picked: picked.includes(option.id),
                right: attempt && correctOptionIds(attempt).includes(option.id),
                wrong: attempt && !attempt.correct && picked.includes(option.id) && !correctOptionIds(attempt).includes(option.id),
              }"
              :disabled="!!attempt"
              @click="toggleOption(option.id)"
            >
              <span class="q-key">{{ option.text }}</span>
              <span v-if="attempt && correctOptionIds(attempt).includes(option.id)" class="q-badge">正确答案</span>
              <span v-else-if="attempt && !attempt.correct && picked.includes(option.id)" class="q-badge is-bad">你的选择</span>
            </button>
          </div>

          <div v-if="attempt" class="dash-notice" :class="attempt.correct ? 'is-right' : 'is-wrong'">
            <b>{{ attempt.correct ? '回答正确' : '回答错误' }}</b>
            · 得分 {{ attempt.score }} / {{ attempt.maxScore }}
            <span v-if="!attempt.correct && attempt.wrongItemId" class="q-sync">已写入错题本</span>
            <p>{{ attempt.explanation.summary }}</p>
            <ul v-if="attempt.explanation.steps.length" class="rail-notes">
              <li v-for="(step, i) in attempt.explanation.steps" :key="i">{{ step }}</li>
            </ul>
            <p v-if="attempt.explanation.hints.length" class="q-hints">
              提示：{{ attempt.explanation.hints.join('；') }}
            </p>
            <RouterLink to="/dashboard" class="q-link">查看掌握度与推荐练习</RouterLink>
          </div>

          <div class="question-actions">
            <button class="btn secondary" :disabled="index === 0" @click="prev">上一题</button>
            <button v-if="!attempt" class="btn" :disabled="busy || !picked.length" @click="submit">
              提交答案
            </button>
            <button v-else class="btn" :disabled="index >= total - 1" @click="next">下一题</button>
          </div>
        </template>
      </section>
    </div>

    <aside class="dash-rail">
      <section class="card rail-card">
        <div class="card-heading"><h2>练习概览</h2></div>
        <ul class="rail-stats">
          <li><span>本轮题目</span><b>{{ total || '—' }}</b></li>
          <li><span>已作答</span><b>{{ answered }}</b></li>
          <li><span>正确</span><b>{{ correctCount }}</b></li>
          <li><span>错题本</span><b>{{ wrongTotal }}</b></li>
        </ul>
        <p class="muted small">
          {{ answered === 0 ? '还没有作答记录。' : `已完成 ${answered} / ${total} 题。` }}
        </p>
      </section>

      <section class="card rail-card">
        <div class="card-heading">
          <h2>错题本</h2>
          <span class="muted small">最近 5 条 / 共 {{ wrongTotal }} 条</span>
        </div>
        <p v-if="!wrongItems.length" class="muted small">还没有错题，先做一组练习吧。</p>
        <div v-else class="rail-list">
          <div v-for="item in wrongItems" :key="item.id" class="rail-item">
            <button class="rail-item-main" type="button" @click="toggleHistory(item)">
              <b>{{ item.question.stem.slice(0, 18) }}…</b>
              <span>作答 {{ item.attemptCount }} 次 · {{ item.mastered ? '已掌握' : '待复习' }}</span>
            </button>
            <div v-if="historyId === item.id" class="rail-history">
              <p v-if="historyLoading" class="muted small">正在读取作答历史…</p>
              <ul v-else-if="history.length">
                <li v-for="record in history" :key="record.id">
                  <span>{{ new Date(record.createdAt).toLocaleString('zh-CN') }}</span>
                  <span :class="record.correct ? 'seq-right' : 'seq-wrong'">
                    {{ record.correct ? '答对' : '答错' }}
                  </span>
                  <span>{{ record.score }} / {{ record.maxScore }} 分</span>
                </li>
              </ul>
              <p v-else class="muted small">这条错题还没有历史记录。</p>
            </div>
          </div>
        </div>
      </section>

      <section class="card rail-card">
        <div class="card-heading"><h2>让练习更有效</h2></div>
        <ul class="rail-notes">
          <li>先做每日一练，再用专项训练补薄弱知识点。</li>
          <li>错题按最近作答时间排列，优先复习反复错的。</li>
          <li>批改与解析来自接口，不理解时可在 AI 答疑追问。</li>
        </ul>
        <RouterLink to="/qa" class="btn secondary block">去 AI 答疑</RouterLink>
      </section>
    </aside>
  </div>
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
  color: #111827;
}
.q-options {
  display: flex;
  flex-direction: column;
  gap: 8px;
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
  color: #1f2937;
  cursor: pointer;
  transition: border-color 0.15s ease, background 0.15s ease;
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
  color: #047857;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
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
  border-color: #bbf7d0;
  background: #f0fdf4;
}
.q-option.wrong {
  border-color: #fecaca;
  background: #fef2f2;
}
.dash-notice.is-right {
  border-color: #bbf7d0;
  background: #f0fdf4;
  color: #047857;
}
.dash-notice.is-wrong {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}
.q-sync {
  margin-left: 6px;
  font-size: 10.5px;
  border: 1px solid currentColor;
  border-radius: 999px;
  padding: 0 6px;
}
.q-hints {
  margin: 6px 0 0;
  font-size: 11.5px;
  color: #6b7280;
}
.q-link {
  display: inline-block;
  margin-top: 8px;
  font-size: 11.5px;
  color: #0f766e;
  text-decoration: underline;
}
.question-actions {
  display: flex;
  gap: 10px;
  margin-top: 14px;
}
.rail-item-main {
  display: block;
  width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.rail-history {
  margin-top: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #fafbfc;
}
.rail-history ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 4px;
  font-size: 11px;
  color: #4b5563;
}
.rail-history li {
  display: flex;
  gap: 8px;
  justify-content: space-between;
}
.seq-right {
  color: #047857;
}
.seq-wrong {
  color: #b91c1c;
}
</style>
