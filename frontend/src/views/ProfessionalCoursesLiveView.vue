<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import { execute, waitJob } from '../api/contract';
import { ApiError } from '../api/client';
import type { Explanation, KnowledgeNode, Question, Subject } from '../api/generated';
import { majorLabel, majors } from '../domain/majors';
import { useAppStore } from '../stores/app';

interface Course {
  subject: Subject;
  nodes: KnowledgeNode[];
  edition: string;
  error: string;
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
const expandedChapters = ref<Set<string>>(new Set());
const questions = ref<Question[]>([]);
const activeCourseId = ref('');
const editions = ref('');
const explanations = ref<Record<string, Explanation>>({});
const explaining = ref('');
const busy = ref(false);
const questionBusy = ref(false);
const errorText = ref('');
const notice = ref('');
let contentRequest = 0;

const courseCount = computed(() => courses.value.length);
const chapterCount = computed(() =>
  courses.value.reduce((total, course) => total + chaptersOf(course).length, 0),
);
const pointCount = computed(() =>
  courses.value.reduce((total, course) => total + topicsCount(course), 0),
);
const activeCourse = computed(
  () => courses.value.find((course) => course.subject.id === activeCourseId.value) ?? null,
);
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
    courses.value.length > 0 &&
    courses.value.every(
      (course) =>
        isCourseOpen(course.subject.id) &&
        chaptersOf(course).every((chapter) => isChapterOpen(chapter.id)),
    ),
);

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function reset() {
  courses.value = [];
  openCourses.value = [];
  expandedChapters.value = new Set();
  questions.value = [];
  activeCourseId.value = '';
  editions.value = '';
  explanations.value = {};
  errorText.value = '';
  notice.value = '';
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

function isChapterOpen(id: string): boolean {
  return expandedChapters.value.has(id);
}

function toggleChapter(id: string) {
  const next = new Set(expandedChapters.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expandedChapters.value = next;
}

/** 一键对照：要么全部展开看全貌，要么全部收起回到只列课程名。 */
function toggleAll() {
  if (allExpanded.value) {
    openCourses.value = [];
    expandedChapters.value = new Set();
    return;
  }
  openCourses.value = courses.value.map((course) => course.subject.id);
  expandedChapters.value = new Set(
    courses.value.flatMap((course) => chaptersOf(course).map((chapter) => chapter.id)),
  );
}

async function loadCourses() {
  if (!discipline.value) return;
  const request = ++contentRequest;
  busy.value = true;
  errorText.value = '';
  notice.value = '';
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
    activeCourseId.value =
      loaded.find((course) => course.nodes.length > 0)?.subject.id ??
      loaded[0]?.subject.id ??
      '';
    await loadQuestions();
  } catch (error) {
    if (request !== contentRequest) return;
    errorText.value = msg(error, '专业类别的共享知识体系读取失败，请稍后重试');
  } finally {
    if (request === contentRequest) busy.value = false;
  }
}

async function loadQuestions() {
  if (!activeCourseId.value) return;
  const request = contentRequest;
  questionBusy.value = true;
  questions.value = [];
  explanations.value = {};
  notice.value = '';
  try {
    const page = await execute('op034', {
      query: { subjectId: activeCourseId.value, page: 1, pageSize: 8 },
    });
    if (request !== contentRequest) return;
    questions.value = page.items;
  } catch (error) {
    if (request !== contentRequest) return;
    notice.value = msg(error, '真题读取失败，请稍后重试');
  } finally {
    if (request === contentRequest) questionBusy.value = false;
  }
}

function chooseCourse(id: string) {
  activeCourseId.value = id;
  void loadQuestions();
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
  discipline,
  () => {
    contentRequest++;
    busy.value = false;
    reset();
    if (discipline.value) void loadCourses();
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
        以考研初试科目为准，同类专业共用同一套课程；课程默认收起，点课程名展开章节，点章节名展开知识点。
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
            <div
              v-for="chapter in chaptersOf(course)"
              :key="chapter.id"
              class="chapter-block"
            >
              <button
                class="node-head"
                type="button"
                :aria-expanded="isChapterOpen(chapter.id)"
                @click="toggleChapter(chapter.id)"
              >
                <span class="caret" :class="{ open: isChapterOpen(chapter.id) }">
                  <AppIcon name="chevron" :size="13" />
                </span>
                <span class="node-name">{{ chapter.name }}</span>
                <span class="node-count">{{ topicsOf(course, chapter.id).length }} 个知识点</span>
              </button>
              <div v-if="isChapterOpen(chapter.id)" class="child-list">
                <div
                  v-for="topic in topicsOf(course, chapter.id)"
                  :key="topic.id"
                  class="child-row"
                >
                  <span class="child-dot"></span>
                  <div class="child-main">
                    <div class="child-name">{{ topic.name }}</div>
                  </div>
                </div>
                <p v-if="!topicsOf(course, chapter.id).length" class="muted small chapter-empty">
                  该章节暂未配置知识点。
                </p>
              </div>
            </div>
          </div>
        </article>
      </div>
    </section>

    <section v-if="courses.length" class="card">
      <div class="card-heading">
        <h2>真题与讲解</h2>
        <span class="muted small">
          {{ activeCourse?.subject.name ?? '选择课程' }} · {{ questions.length }} 道
        </span>
      </div>
      <div class="chip-row">
        <button
          v-for="course in courses"
          :key="course.subject.id"
          type="button"
          class="chip"
          :class="{ active: course.subject.id === activeCourseId }"
          @click="chooseCourse(course.subject.id)"
        >
          {{ course.subject.name }}
        </button>
      </div>
      <p v-if="notice" class="muted small">{{ notice }}</p>
      <p v-else-if="questionBusy" class="muted small">正在读取真题…</p>
      <p v-else-if="!questions.length" class="muted small">
        该课程暂未登记真题，可先按知识点复习。
      </p>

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
            <div class="book-meta">
              {{ book.course }} · {{ book.edition || '版本未标注' }}
            </div>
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
.chapter-empty {
  margin: 0;
  padding: 2px 8px 8px;
}
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin-bottom: 10px;
}
.chip {
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid #e5e7eb;
  background: #fff;
  color: var(--c-text-2);
  font-size: 11.5px;
  cursor: pointer;
}
.chip:hover {
  border-color: var(--c-accent-ring);
}
.chip.active {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-weight: 600;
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
  max-width: 100%;
  box-sizing: border-box;
  overflow: hidden;
}
.explain-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 8px;
  font-size: 12.5px;
}
.explain-head strong {
  flex: 1 1 180px;
  min-width: 0;
  line-height: 1.55;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-tag {
  flex: 0 1 auto;
  max-width: 100%;
  min-width: 0;
  padding: 2px 8px;
  border-radius: 10px;
  background: #eef2ff;
  color: #be7b54;
  font-size: 10.5px;
  line-height: 1.55;
  white-space: normal;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-summary {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-text-2);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-steps {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.75;
  color: var(--c-text-2);
}
.explain-steps li,
.explain-hints li {
  overflow-wrap: anywhere;
  word-break: break-word;
}
.explain-hints {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 11.5px;
  line-height: 1.7;
  color: #685f51;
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