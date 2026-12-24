<script setup lang="ts">
// 【答辩】专业课页面：loadCourses() 调 op031 取学科+参考书、op032 取知识树；loadQuestions() 调 op034 取真题；explainQuestion() 调 op035 生成异步讲解。
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import { execute, waitJob } from '../api/contract';
import { ApiError } from '../api/client';
import type { KnowledgeNode, Subject } from '../api/generated';
import { fixedExplanation, FIXED_MODEL_VERSION } from '../data/fixed-explanations';
import { majorLabel, majors } from '../domain/majors';
import { useAppStore } from '../stores/app';

interface Course {
  subject: Subject;
  nodes: KnowledgeNode[];
  edition: string;
  error: string;
}

interface ReaderExplanation {
  kind: string;
  title: string;
  summary: string;
  steps: string[];
  hints: string[];
  method: string;
  modelVersion: string;
}

const app = useAppStore();
const choice = computed(() => app.major);
const programId = computed(() => choice.value?.programId ?? '');
const discipline = computed(
  () => majors.find((item) => item.key === choice.value?.discipline)?.api ?? null,
);
const year = computed(() => choice.value?.year ?? 2026);

const courses = ref<Course[]>([]);
/** 默认全部收起：先只铺课程名，展开后再看章节，避免一次刷出整棵知识树。 */
const openCourses = ref<string[]>([]);
const activeChapterId = ref('');
const editions = ref('');
const busy = ref(false);
const errorText = ref('');
const level = ref<'basic' | 'standard' | 'advanced'>('standard');
const explanation = ref<ReaderExplanation | null>(null);
const explanationNotice = ref('');
const explainError = ref('');
const explaining = ref(false);
const fixedOnly = ref(false);
const FIXED_NOTICE = '当前显示本地固定讲解，未调用 AI 模型；接入模型后会自动改为生成讲解。';
let explainController: AbortController | undefined;
let contentRequest = 0;

const courseCount = computed(() => courses.value.length);
const chapterCount = computed(() =>
  courses.value.reduce((total, course) => total + chaptersOf(course).length, 0),
);
const pointCount = computed(() =>
  courses.value.reduce((total, course) => total + topicsCount(course), 0),
);
const activeChapter = computed(() => {
  for (const course of courses.value) {
    const chapter = chaptersOf(course).find((node) => node.id === activeChapterId.value);
    if (chapter) return { course, chapter, topics: topicsOf(course, chapter.id) };
  }
  return null;
});
const books = computed(() =>
  courses.value.flatMap((course) =>
    (course.subject.books ?? []).map((book) => ({
      id: `${course.subject.id}:${book.id}`,
      course: course.subject.name,
      title: book.title,
      edition: book.edition,
    })),
  ),
);
const editionText = computed(() =>
  editions.value
    ? editions.value
        .split('、')
        .map((item) => (item === 'shared-v1' || item === 'shared-v2' ? '通用共享版' : item))
        .join('、')
    : '未标注',
);
const allExpanded = computed(
  () =>
    courses.value.length > 0 && courses.value.every((course) => isCourseOpen(course.subject.id)),
);

function msg(error: unknown, fallback: string): string {
  if (error instanceof ApiError && error.message) return error.message;
  if (error instanceof Error && error.message) return error.message;
  return fallback;
}

function explanationVersionLabel(version?: string): string {
  if (!version) return '智能讲解';
  if (version.startsWith('local-fixed')) return '本地预置讲解';
  return 'AI 生成讲解';
}

/** 后端未配置大模型时会明确给出这句；命中后改用本地固定讲解。 */
function modelMissing(error: unknown): boolean {
  return error instanceof Error && error.message.includes('尚未配置模型服务');
}

function uid(): string {
  return crypto.randomUUID();
}

function fixedForActive(): ReaderExplanation | null {
  const current = activeChapter.value;
  if (!current) return null;
  return fixedExplanation(current.chapter, level.value, current.course.subject.name);
}

function stopExplanation(): void {
  explainController?.abort();
  explainController = undefined;
  explaining.value = false;
}

function reset() {
  stopExplanation();
  courses.value = [];
  openCourses.value = [];
  activeChapterId.value = '';
  editions.value = '';
  errorText.value = '';
  explanation.value = null;
  explanationNotice.value = '';
  explainError.value = '';
}

function chaptersOf(course: Course): KnowledgeNode[] {
  return course.nodes.filter((node) => node.depth === 0);
}

function topicsOf(course: Course, chapterId: string): KnowledgeNode[] {
  return course.nodes.filter((node) => node.parentId === chapterId);
}

function topicsCount(course: Course): number {
  return course.nodes.filter((node) => node.depth > 0).length;
}

function isCourseOpen(id: string): boolean {
  return openCourses.value.includes(id);
}

function toggleCourse(id: string) {
  openCourses.value = isCourseOpen(id)
    ? openCourses.value.filter((item) => item !== id)
    : [...openCourses.value, id];
}

/** 点击章节后，在下方阅读区展示该章节的知识体系。 */
function chooseChapter(id: string) {
  activeChapterId.value = id;
  stopExplanation();
  explanation.value = fixedOnly.value ? fixedForActive() : null;
  explanationNotice.value = fixedOnly.value ? FIXED_NOTICE : '';
  explainError.value = '';
}

/** 为当前章节生成服务端分层讲解；无模型时降级为本地固定讲解。 */
async function explain() {
  const current = activeChapter.value;
  if (!current) return;
  if (fixedOnly.value) {
    explanation.value = fixedForActive();
    explanationNotice.value = FIXED_NOTICE;
    explainError.value = '';
    return;
  }
  explainController?.abort();
  const controller = new AbortController();
  explainController = controller;
  explaining.value = true;
  explainError.value = '';
  explanationNotice.value = '正在生成分层讲解…';
  try {
    const accepted = await execute(
      'op026',
      { body: { knowledgeId: current.chapter.id, level: level.value, version: 1 } },
      { key: uid() },
    );
    const job = await waitJob(accepted.jobId, controller.signal, (status) => {
      const phase = status.status === 'running' ? '生成中' : '排队中';
      explanationNotice.value = `讲解${phase} · ${status.progress}%`;
    });
    const result = job as unknown as ReaderExplanation | null;
    if (result && result.kind === 'explanation') {
      explanation.value = result;
      explanationNotice.value = '';
    } else {
      explanationNotice.value = '讲解已生成，但返回内容为空';
    }
  } catch (error) {
    if (controller.signal.aborted) return;
    if (modelMissing(error)) {
      fixedOnly.value = true;
      explanation.value = fixedForActive();
      explanationNotice.value = FIXED_NOTICE;
      explainError.value = '';
    } else {
      explainError.value = msg(error, '讲解生成失败，请稍后重试');
      explanationNotice.value = '';
    }
  } finally {
    if (explainController === controller) {
      explainController = undefined;
      explaining.value = false;
    }
  }
}

/** 一键展开所有课程的章节；再次点击收起回只列课程名。 */
function toggleAll() {
  openCourses.value = allExpanded.value ? [] : courses.value.map((course) => course.subject.id);
}

async function loadCourses() {
  if (!discipline.value) return;
  const request = ++contentRequest;
  stopExplanation();
  busy.value = true;
  errorText.value = '';
  activeChapterId.value = '';
  explanation.value = null;
  explanationNotice.value = '';
  explainError.value = '';
  courses.value = [];
  try {
    const list = await execute('op031', {
      query: {
        discipline: discipline.value,
      },
    });
    if (request !== contentRequest) return;
    const loaded = await Promise.all(
      list.items.map(async (subject): Promise<Course> => {
        try {
          const tree = (await execute('op032', {
            query: { subjectId: subject.id },
          })) as unknown as { nodes: KnowledgeNode[]; edition?: string };
          return {
            subject,
            nodes: (tree.nodes ?? []).slice().sort((a, b) => a.order - b.order),
            edition: tree.edition ?? '',
            error: '',
          };
        } catch (error) {
          return {
            subject,
            nodes: [],
            edition: '',
            error: msg(error, `${subject.name}的知识体系读取失败`),
          };
        }
      }),
    );
    if (request !== contentRequest) return;
    courses.value = loaded;
    editions.value = [...new Set(loaded.map((course) => course.edition).filter(Boolean))].join(
      ' / ',
    );
  } catch (error) {
    if (request !== contentRequest) return;
    errorText.value = msg(error, '专业类别的共享知识体系读取失败，请稍后重试');
  } finally {
    if (request === contentRequest) busy.value = false;
  }
}

watch(
  discipline,
  () => {
    contentRequest++;
    busy.value = false;
    reset();
    if (discipline.value) void loadCourses();
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  stopExplanation();
});
</script>

<template>
  <section class="card scope-bar">
    <span class="scope-mark">{{ (choice?.label ?? '未')[0] }}</span>
    <div class="scope-main">
      <div class="scope-title">我的专业 · {{ choice?.label ?? '还没有选择报考专业' }}</div>
      <p class="muted">
        <template v-if="programId">报考目标：{{ choice?.schoolName }} · {{ year }} 年</template>
        <template v-else>在个人主页选定院校专业后，这里才会显示你的专业。</template>
      </p>
      <p v-if="programId" class="muted">
        共享知识体系：{{ majorLabel(choice?.discipline ?? '其他') }}类 ·
        同类专业共用，与学校和年份无关
      </p>
    </div>
    <RouterLink v-if="!programId" to="/profile" class="btn secondary"
      >去选择专业<AppIcon name="arrow" :size="14"
    /></RouterLink>
  </section>

  <section v-if="!programId" class="card">
    <div class="dash-empty">
      <h3>还没有选定院校专业</h3>
      <p>选择报考专业后，系统按专业所属类别关联共享知识体系。</p>
      <RouterLink to="/profile" class="btn">去个人主页选择专业</RouterLink>
    </div>
  </section>

  <template v-else>
    <p v-if="errorText" class="dash-error">{{ errorText }}</p>

    <section v-if="!busy && !errorText && !courses.length" class="card">
      <div class="dash-empty">
        <h3>{{ discipline ? '该专业类别暂无共享知识体系' : '该专业尚未匹配到知识体系类别' }}</h3>
        <p>{{ choice?.programName }}</p>
        <p>知识体系按专业类别配置，学校和招生年份不影响展示。</p>
      </div>
    </section>

    <section v-if="courses.length" class="card">
      <div class="card-heading">
        <h2>本专业要学的课程</h2>
        <div class="head-actions">
          <span class="muted small">
            {{ courseCount }} 门课 · {{ chapterCount }} 章 · {{ pointCount }} 个知识点
          </span>
          <button class="btn secondary" @click="toggleAll">
            {{ allExpanded ? '全部收起' : '全部展开' }}
          </button>
        </div>
      </div>
      <p class="muted small course-hint">
        以考研初试科目为准，同类专业共用同一套课程；点课程名展开章节，点章节名查看该章节下的知识体系。
      </p>

      <div class="course-list">
        <article
          v-for="(course, index) in courses"
          :key="course.subject.id"
          class="course-card"
          :class="{ open: isCourseOpen(course.subject.id) }"
        >
          <button
            class="course-head"
            type="button"
            :aria-expanded="isCourseOpen(course.subject.id)"
            @click="toggleCourse(course.subject.id)"
          >
            <span class="course-index">{{ index + 1 }}</span>
            <span class="course-main">
              <span class="course-name">{{ course.subject.name }}</span>
              <span class="course-meta">
                {{ chaptersOf(course).length }} 章 · {{ topicsCount(course) }} 个知识点
                <template v-if="(course.subject.books ?? []).length">
                  · {{ (course.subject.books ?? []).length }} 本参考书
                </template>
              </span>
            </span>
            <span class="toggle-pill" :class="{ open: isCourseOpen(course.subject.id) }">
              {{ isCourseOpen(course.subject.id) ? '收起章节' : `${chaptersOf(course).length} 章` }}
              <span class="pill-caret" aria-hidden="true">{{
                isCourseOpen(course.subject.id) ? '▲' : '▼'
              }}</span>
            </span>
          </button>

          <p v-if="course.error" class="dash-error course-error">{{ course.error }}</p>
          <p
            v-else-if="isCourseOpen(course.subject.id) && !course.nodes.length"
            class="muted small course-error"
          >
            该课程暂未配置章节与知识点。
          </p>

          <div v-if="isCourseOpen(course.subject.id) && course.nodes.length" class="chapter-list">
            <div v-for="chapter in chaptersOf(course)" :key="chapter.id" class="chapter-block">
              <button
                class="node-head"
                :class="{ active: chapter.id === activeChapterId }"
                type="button"
                :aria-pressed="chapter.id === activeChapterId"
                @click="chooseChapter(chapter.id)"
              >
                <span class="caret">
                  <AppIcon name="chevron" :size="13" />
                </span>
                <span class="node-name">{{ chapter.name }}</span>
                <span class="node-count">{{ topicsOf(course, chapter.id).length }} 个知识点</span>
                <span class="node-view">查看</span>
              </button>
            </div>
          </div>
        </article>
      </div>
    </section>

    <section v-if="activeChapter" class="card reader-card">
      <div class="card-heading">
        <div class="reader-title">
          <h2>{{ activeChapter.chapter.name }}</h2>
          <p class="muted small">{{ activeChapter.course.subject.name }} · 章节知识体系</p>
        </div>
        <div class="reader-tools">
          <select
            v-model="level"
            class="subject-select"
            aria-label="讲解层级"
            :disabled="explaining"
          >
            <option value="basic">入门</option>
            <option value="standard">标准</option>
            <option value="advanced">进阶</option>
          </select>
          <button class="btn" type="button" :disabled="explaining" @click="explain">
            <AppIcon name="spark" :size="15" />{{ explaining ? '生成中…' : '生成分层讲解' }}
          </button>
        </div>
      </div>
      <p class="reader-meta">
        <span class="tag">章节</span>
        <span>所属课程：{{ activeChapter.course.subject.name }}</span>
        <span>{{ activeChapter.topics.length }} 个知识点</span>
        <span>知识体系版本：{{ editionText }}</span>
        <span v-if="explanationNotice" class="reader-notice">{{ explanationNotice }}</span>
      </p>
      <div class="reader-grid">
        <div class="reader-main">
          <p class="block-title">本章知识体系</p>
          <p class="muted small reader-hint">
            章节下的知识点按顺序排列；点击右上角可生成这一章的分层讲解。
          </p>
          <ol v-if="activeChapter.topics.length" class="knowledge-list">
            <li v-for="(topic, index) in activeChapter.topics" :key="topic.id">
              <span class="knowledge-index">{{ index + 1 }}</span>
              <span class="knowledge-name">{{ topic.name }}</span>
            </li>
          </ol>
          <p v-else class="muted small">该章节暂未配置知识点。</p>

          <p class="block-title content-divider">分层讲解</p>
          <template v-if="explanation">
            <p class="summary">{{ explanation.summary }}</p>
            <ol class="explain-steps">
              <li v-for="(step, index) in explanation.steps" :key="index">{{ step }}</li>
            </ol>
            <p v-if="explanation.hints.length" class="explain-hint">
              提示：{{ explanation.hints.join('；') }}
            </p>
            <p class="explain-meta">
              {{ explanation.method }} · {{ explanationVersionLabel(explanation.modelVersion) }}
            </p>
            <p v-if="explanation.modelVersion === FIXED_MODEL_VERSION" class="explain-hint">
              这份讲解是本地预置的学习思路，没有调用 AI 模型；接入模型后会自动切换为生成讲解。
            </p>
          </template>
          <div v-else class="explain-empty">
            <p>尚未生成这一章的分层讲解。</p>
            <p>选择讲解层级后，点击右上角「生成分层讲解」。</p>
          </div>
          <p v-if="explainError" class="dash-error">{{ explainError }}</p>
          <p class="explain-meta">讲解由服务端按章节生成，仅供参考，不代表考试范围。</p>
        </div>
        <aside class="reader-side">
          <p class="block-title">章节信息</p>
          <dl class="chapter-facts">
            <div>
              <dt>所属课程</dt>
              <dd>{{ activeChapter.course.subject.name }}</dd>
            </div>
            <div>
              <dt>章节</dt>
              <dd>{{ activeChapter.chapter.name }}</dd>
            </div>
            <div>
              <dt>知识点</dt>
              <dd>{{ activeChapter.topics.length }} 个</dd>
            </div>
            <div>
              <dt>体系版本</dt>
              <dd>{{ editionText }}</dd>
            </div>
          </dl>
          <p class="side-note">
            此页用于按章节学习知识体系；专业课题目练习请前往刷题页，在“学科”中选择“专业课”。
          </p>
        </aside>
      </div>
    </section>

    <section v-if="busy && !courses.length" class="card">
      <div class="dash-empty"><h3>正在读取专业内容…</h3></div>
    </section>

    <div v-if="courses.length" class="panel-grid">
      <section class="card">
        <div class="card-heading">
          <h2>通用参考书</h2>
          <span class="muted small">{{ books.length }} 本</span>
        </div>
        <ul v-if="books.length" class="book-list">
          <li v-for="book in books" :key="book.id">
            <div class="book-title">{{ book.title }}</div>
            <div class="book-meta">{{ book.course }} · {{ book.edition || '版本未标注' }}</div>
          </li>
        </ul>
        <p v-else class="muted small">该类别尚未登记通用参考书，知识体系可正常学习。</p>
        <p class="muted small book-note">
          知识体系版本：{{ editionText }}；类别内的专业共用同一套科目与知识点。
        </p>
      </section>

      <section class="card">
        <div class="card-heading"><h2>备考提醒</h2></div>
        <ul class="rail-notes">
          <li>当前展示专业类别的共享基础知识体系。</li>
          <li>点击章节名即可查看该章节下的知识点。</li>
          <li>专业课题目请到刷题页，在“学科”中选择“专业课”。</li>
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
.course-hint {
  margin: -2px 0 12px;
}
/* 收纳容器：默认只铺 5 行课程，多的滚动查看，不再一次把整棵知识树铺满页面。 */
.course-list {
  display: grid;
  gap: 8px;
  align-content: start;
  grid-auto-rows: min-content;
  max-height: calc(64px * 5 + 8px * 4);
  overflow-y: auto;
  overscroll-behavior: contain;
  scroll-snap-type: y proximity;
  padding-right: 2px;
}
.course-card {
  border: 1px solid #eceef1;
  border-radius: 10px;
  background: #fff;
  overflow: hidden;
  scroll-snap-align: start;
  transition: border-color 0.15s ease;
  /* 覆盖 styles.css:831 里旧演示卡片的 min-height: 200px，收起时只占一行。 */
  min-height: 0;
}
.course-card.open {
  border-color: var(--c-accent);
}
.course-head {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 62px;
  padding: 10px 14px;
  background: transparent;
  border: 0;
  text-align: left;
  cursor: pointer;
}
.course-head:hover {
  background: #fafbfd;
}
.toggle-pill {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid #e6e8ec;
  background: #f7f8fa;
  color: var(--c-muted);
  font-size: 11px;
  line-height: 1.5;
  white-space: nowrap;
}
.toggle-pill.open {
  border-color: transparent;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
}
.pill-caret {
  font-size: 8px;
}
.course-index {
  flex: none;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 7px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 11px;
  font-weight: 600;
}
.course-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.course-name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--c-text);
}
.course-meta {
  font-size: 11px;
  color: var(--c-muted);
}
.course-error {
  padding: 0 14px 12px;
}
.chapter-list {
  padding: 0 14px 8px;
}
.chapter-block + .chapter-block {
  border-top: 1px solid #f4f5f7;
}
.node-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 10px 4px;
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
.node-head.active {
  background: var(--c-accent-soft);
}
.node-head.active .caret {
  transform: rotate(90deg);
}
.node-head.active .node-name {
  color: var(--c-accent-dark);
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
.node-view {
  flex: none;
  padding: 2px 9px;
  border: 1px solid #e6e8ec;
  border-radius: 999px;
  background: #fff;
  color: var(--c-muted);
  font-size: 10.5px;
  line-height: 1.6;
  white-space: nowrap;
}
.node-head:hover .node-view,
.node-head.active .node-view {
  border-color: transparent;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
}
.reader-title {
  min-width: 0;
}
.reader-title h2 {
  margin: 0;
  font-size: 16px;
  line-height: 1.4;
  color: var(--c-text);
}
.reader-title p {
  margin: 3px 0 0;
}
.reader-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.reader-tools .btn {
  padding: 6px 11px;
  font-size: 12px;
}
.subject-select {
  height: 28px;
  padding: 0 26px 0 10px;
  border: 1px solid #f2ece9;
  border-radius: 7px;
  background: #fff;
  font-size: 12px;
  color: #3c372f;
  cursor: pointer;
}
.reader-meta {
  margin: 0 0 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  font-size: 11.5px;
  color: #7d8e9d;
}
.reader-notice {
  color: var(--c-accent-dark);
}
.reader-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 28px;
}
.reader-main {
  min-width: 0;
}
.reader-hint {
  margin: -2px 0 10px;
}
.block-title {
  margin: 0 0 8px;
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #6f8291;
}
.content-divider {
  margin-top: 20px;
}
.knowledge-list {
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid #f4f1ef;
}
.knowledge-list li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid #f4f1ef;
}
.knowledge-index {
  flex: none;
  width: 21px;
  height: 21px;
  display: grid;
  place-items: center;
  border-radius: 6px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 10.5px;
  font-weight: 600;
}
.knowledge-name {
  flex: 1;
  min-width: 0;
  padding-top: 1px;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--c-text);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.summary {
  margin: 0;
  padding: 14px 16px;
  border-radius: 8px;
  background: #f7faf9;
  font-size: 12.5px;
  line-height: 1.9;
  color: #4f4a42;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-steps {
  margin: 10px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.9;
  color: #57524a;
}
.explain-steps li {
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-hint {
  margin: 10px 0 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: #fdf6ec;
  font-size: 11.5px;
  line-height: 1.7;
  color: #8a5a1f;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-empty {
  padding: 22px 16px;
  border: 1px dashed #eee7e3;
  border-radius: 8px;
  text-align: center;
  font-size: 12px;
  line-height: 1.9;
  color: #7d8e9d;
}
.explain-empty p {
  margin: 0;
}
.explain-meta {
  margin: 10px 0 0;
  font-size: 10.5px;
  line-height: 1.7;
  color: #b3a49c;
}
.reader-side {
  min-width: 0;
  padding-left: 24px;
  border-left: 1px solid #f4f1ef;
}
.chapter-facts {
  margin: 0;
}
.chapter-facts > div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  border-top: 1px solid #f7f3f1;
}
.chapter-facts > div:first-child {
  padding-top: 0;
  border-top: 0;
}
.chapter-facts dt {
  flex: none;
  font-size: 11.5px;
  color: #7d8e9d;
}
.chapter-facts dd {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: #3c372f;
  text-align: right;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.side-note {
  margin: 16px 0 0;
  padding-top: 12px;
  border-top: 1px dashed #f2ece9;
  font-size: 10.5px;
  line-height: 1.7;
  color: #b3a49c;
}
@media (max-width: 1100px) {
  .reader-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .reader-side {
    padding-left: 0;
    padding-top: 16px;
    border-left: 0;
    border-top: 1px solid #f4f1ef;
  }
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
