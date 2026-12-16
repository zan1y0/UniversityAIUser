<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import { execute, waitJob } from '../api/contract';
import { ApiError } from '../api/client';
import type { Explanation, KnowledgeNode, Question, Subject } from '../api/generated';
import { apiDiscipline, majorLabel, majors } from '../domain/majors';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const choice = computed(() => app.major);
const programId = computed(() => choice.value?.programId ?? '');
const discipline = computed(() => apiDiscipline(choice.value?.discipline ?? '计算机'));
const year = computed(() => choice.value?.year ?? 2026);

const subjects = ref<Subject[]>([]);
const subjectId = ref('');
const nodes = ref<KnowledgeNode[]>([]);
const questions = ref<Question[]>([]);
const editions = ref('');
const expanded = ref<Set<string>>(new Set());
const explanations = ref<Record<string, Explanation>>({});
const explaining = ref('');
const busy = ref(false);
const errorText = ref('');
const notice = ref('');
let contentRequest = 0;

const activeSubject = computed(() => subjects.value.find((s) => s.id === subjectId.value) ?? null);
const roots = computed(() => nodes.value.filter((n) => n.depth === 0));
const childrenOf = (id: string) => nodes.value.filter((n) => n.parentId === id);
const books = computed(() => activeSubject.value?.books ?? []);

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function reset() {
  subjects.value = [];
  subjectId.value = '';
  nodes.value = [];
  questions.value = [];
  editions.value = '';
  expanded.value = new Set();
  explanations.value = {};
  errorText.value = '';
  notice.value = '';
}

function toggle(id: string) {
  const next = new Set(expanded.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expanded.value = next;
}

async function loadSubjects() {
  if (!programId.value) return;
  if (!majors.some((item) => item.key === choice.value?.discipline)) return;
  const request = ++contentRequest;
  busy.value = true;
  errorText.value = '';
  try {
    const list = await execute('op031', {
      query: {
        discipline: discipline.value,
        programId: programId.value,
        year: Number(year.value),
      },
    });
    if (request !== contentRequest) return;
    subjects.value = list.items;
    const first = list.items[0];
    if (first) {
      subjectId.value = first.id;
      await loadDetail();
    } else {
      nodes.value = [];
      questions.value = [];
    }
  } catch (error) {
    if (request !== contentRequest) return;
    errorText.value = msg(error, '学科配置读取失败，请确认个人主页里选择的院校专业仍然有效');
  } finally {
    if (request === contentRequest) busy.value = false;
  }
}

async function loadDetail() {
  if (!subjectId.value) return;
  const request = ++contentRequest;
  const selected = subjectId.value;
  busy.value = true;
  nodes.value = [];
  questions.value = [];
  editions.value = '';
  errorText.value = '';
  expanded.value = new Set();
  explanations.value = {};
  try {
    const tree = (await execute('op032', {
      query: { subjectId: selected },
    })) as unknown as { nodes: KnowledgeNode[]; edition?: string };
    if (request !== contentRequest) return;
    nodes.value = tree.nodes;
    editions.value = tree.edition ?? '';
    const page = await execute('op034', {
      query: { subjectId: selected, page: 1, pageSize: 8 },
    });
    if (request !== contentRequest) return;
    questions.value = page.items;
  } catch (error) {
    if (request !== contentRequest) return;
    errorText.value = msg(error, '知识体系或真题读取失败，请稍后重试');
  } finally {
    if (request === contentRequest) busy.value = false;
  }
}

async function explainQuestion(question: Question) {
  explaining.value = question.id;
  errorText.value = '';
  notice.value = '';
  try {
    const accepted = await execute(
      'op035',
      { body: { questionVersionId: question.versionId, level: 'standard' } },
      { key: crypto.randomUUID() },
    );
    const controller = new AbortController();
    const result = await waitJob(accepted.jobId, controller.signal);
    if (result && result.kind === 'explanation') {
      explanations.value = { ...explanations.value, [question.id]: result };
    } else {
      errorText.value = '讲解没有返回可用内容，请稍后重试';
    }
  } catch (error) {
    errorText.value = msg(error, '真题讲解生成失败，请稍后重试');
  } finally {
    explaining.value = '';
  }
}

watch(
  [programId, discipline, year],
  () => {
    contentRequest++;
    busy.value = false;
    reset();
    if (programId.value) void loadSubjects();
  },
  { immediate: true },
);
</script>

<template>
  <section class="card scope-bar">
    <span class="scope-mark">{{ (choice?.label ?? '未')[0] }}</span>
    <div class="scope-main">
      <div class="scope-title">我的专业 · {{ choice?.label ?? '还没有选择报考专业' }}</div>
      <p class="muted">
        <template v-if="programId"
          >学科门类：{{ majorLabel(choice?.discipline ?? '计算机') }} · {{ choice?.schoolName }} ·
          {{ year }} 年</template
        >
        <template v-else>在个人主页选定院校专业后，这里才会显示你的专业。</template>
      </p>
    </div>
    <RouterLink v-if="!programId" to="/profile" class="btn secondary"
      >去选择专业<AppIcon name="arrow" :size="14"
    /></RouterLink>
  </section>

  <section v-if="!programId" class="card">
    <div class="dash-empty">
      <h3>还没有选定院校专业</h3>
      <p>专业课按「院校专业 + 学科门类 + 年份」发布，先去个人主页选一个专业。</p>
      <RouterLink to="/profile" class="btn">去个人主页选择专业</RouterLink>
    </div>
  </section>

  <template v-else>
    <p v-if="errorText" class="dash-error">{{ errorText }}</p>

    <section v-if="!busy && !errorText && !subjects.length" class="card">
      <div class="dash-empty">
        <h3>该院校专业暂未配置专业课知识体系</h3>
        <p>{{ choice?.schoolName }} · {{ choice?.programName }} · {{ year }} 年</p>
        <p>报考专业已选定，课程、参考书和知识点需按该专业补充后展示。</p>
      </div>
    </section>

    <section v-if="subjects.length" class="card">
      <label class="field">
        <span>专业课科目</span>
        <select v-model="subjectId" :disabled="busy" @change="loadDetail">
          <option v-for="item in subjects" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </label>
      <p v-if="!busy && !nodes.length" class="muted small">该科目暂未配置知识点。</p>
    </section>

    <section v-if="nodes.length" class="card">
      <div class="card-heading">
        <h2>知识体系</h2>
        <div class="head-actions">
          <span class="muted small">{{ activeSubject?.name }} · {{ nodes.length }} 个知识点</span>
          <RouterLink to="/profile" class="btn secondary">更换报考专业</RouterLink>
        </div>
      </div>
      <p class="collapse-hint">点章节展开，再点一次收起。</p>
      <div class="dash-list">
        <div v-for="root in roots" :key="root.id" class="node-block">
          <button class="node-head" :aria-expanded="expanded.has(root.id)" @click="toggle(root.id)">
            <span class="caret" :class="{ open: expanded.has(root.id) }">
              <AppIcon name="chevron" :size="13" />
            </span>
            <span class="node-name">{{ root.name }}</span>
            <span class="node-count">{{ childrenOf(root.id).length }} 个子知识点</span>
          </button>
          <div v-if="expanded.has(root.id)" class="child-list">
            <div v-for="child in childrenOf(root.id)" :key="child.id" class="child-row">
              <span class="child-dot"></span>
              <div class="child-main">
                <div class="child-name">{{ child.name }}</div>
                <div class="child-meta">第 {{ child.depth }} 层</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <section v-if="questions.length" class="card">
      <div class="card-heading">
        <h2>历年真题</h2>
        <span class="muted small">{{ notice || `${questions.length} 道` }}</span>
      </div>
      <div class="dash-list">
        <div v-for="question in questions" :key="question.id" class="question-block">
          <div class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">{{ question.stem.slice(0, 40) }}</div>
              <div class="dash-row-meta">
                {{ question.kind }} · {{ question.maxScore }} 分 · {{ question.difficulty }}
              </div>
            </div>
            <button
              class="btn secondary dash-row-btn"
              :disabled="explaining === question.id"
              @click="explainQuestion(question)"
            >
              {{ explaining === question.id ? '生成中…' : '看讲解' }}
            </button>
          </div>
          <div v-if="explanations[question.id]" class="explain-panel">
            <div class="explain-head">
              <strong>{{ explanations[question.id].title }}</strong>
              <span class="explain-tag">{{ explanations[question.id].method }}</span>
            </div>
            <p class="explain-summary">{{ explanations[question.id].summary }}</p>
            <ol class="explain-steps">
              <li v-for="(step, index) in explanations[question.id].steps" :key="index">
                {{ step }}
              </li>
            </ol>
            <ul v-if="explanations[question.id].hints.length" class="explain-hints">
              <li v-for="(hint, index) in explanations[question.id].hints" :key="index">
                {{ hint }}
              </li>
            </ul>
          </div>
        </div>
      </div>
    </section>

    <section v-if="busy && !subjects.length" class="card">
      <div class="dash-empty"><h3>正在读取专业内容…</h3></div>
    </section>

    <div v-if="subjects.length" class="panel-grid">
      <section class="card">
        <div class="card-heading">
          <h2>参考书</h2>
          <span class="muted small">{{ books.length }} 本</span>
        </div>
        <ul v-if="books.length" class="book-list">
          <li v-for="book in books" :key="book.id">
            <div class="book-title">{{ book.title }}</div>
            <div class="book-meta">{{ book.edition || '版本未标注' }}</div>
          </li>
        </ul>
        <p v-else class="muted small">这个学科还没有登记参考书。</p>
        <p class="muted small book-note">
          知识树版本：{{ editions || '未标注' }}；书名与版本以院校公布为准。
        </p>
      </section>

      <section class="card">
        <div class="card-heading"><h2>备考提醒</h2></div>
        <ul class="rail-notes">
          <li>专业课以院校指定参考书为准，版本不同章节会有差异。</li>
          <li>真题先做近三年，再往前倒推考点。</li>
          <li>看讲解前先自己写一遍思路，对照更有效。</li>
        </ul>
      </section>
    </div>
  </template>
</template>

<style scoped>
.scope-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.scope-mark {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 13px;
  font-weight: 600;
}
.scope-main {
  flex: 1;
  min-width: 160px;
}
.scope-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--c-text);
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.head-actions :deep(.btn) {
  padding: 6px 11px;
  font-size: 11.5px;
}
.dash-error {
  margin: 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.collapse-hint {
  margin: -2px 0 8px;
  font-size: 11px;
  color: var(--c-muted);
}
.node-block {
  border-top: 1px solid #f1f2f4;
}
.node-block:first-child {
  border-top: 0;
}
.node-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 12px 4px;
  background: transparent;
  border: 0;
  text-align: left;
  cursor: pointer;
  border-radius: 6px;
}
.node-head:hover {
  background: #fafbfd;
}
.caret {
  display: inline-flex;
  color: #b4a59c;
  transition: transform 0.15s ease;
}
.caret.open {
  transform: rotate(90deg);
}
.node-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}
.node-count {
  font-size: 11px;
  color: var(--c-muted);
}
.child-list {
  padding: 0 0 8px 26px;
}
.child-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 8px;
  border-radius: 6px;
}
.child-row + .child-row {
  margin-top: 2px;
}
.child-dot {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: #dacfc9;
  flex: none;
}
.child-main {
  min-width: 0;
}
.child-name {
  font-size: 12.5px;
  color: var(--c-text-2);
}
.child-meta {
  margin-top: 1px;
  font-size: 10.5px;
  color: #93a2ae;
}
.question-block + .question-block {
  border-top: 1px solid #f1f2f4;
}
.explain-panel {
  margin: 2px 0 14px;
  padding: 12px 14px;
  border-radius: 8px;
  background: #fafaf9;
  border: 1px solid #f4f1ef;
}
.explain-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12.5px;
}
.explain-tag {
  flex: none;
  padding: 1px 7px;
  border-radius: 999px;
  background: #eef2ff;
  color: #be7b54;
  font-size: 10.5px;
}
.explain-summary {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-text-2);
}
.explain-steps {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.75;
  color: var(--c-text-2);
}
.explain-hints {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 11.5px;
  line-height: 1.7;
  color: #685f51;
}
.subject-row {
  width: 100%;
  text-align: left;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  cursor: pointer;
}
.subject-row.active {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
}
.book-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.book-list li {
  padding: 8px 0;
  border-top: 1px solid #f1f2f4;
}
.book-list li:first-child {
  border-top: 0;
  padding-top: 2px;
}
.book-title {
  font-size: 12.5px;
  color: var(--c-text);
}
.book-meta {
  margin-top: 2px;
  font-size: 11px;
  color: var(--c-muted);
}
.book-note {
  margin: 10px 0 0;
}
</style>
