<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import RecommendationPanel from '../components/RecommendationPanel.vue';
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { globalSearchApi } from '../api/global-search';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { track, usePageDwell } from '../composables/useBehaviorTracker';
import { useCatalogStore } from '../stores/catalog';
import { useAppStore } from '../stores/app';
import { PUBLIC_SUBJECTS, resolveSubjectTree } from '../domain/live-subjects';
import { apiDiscipline } from '../domain/majors';
import { modelVersionLabel } from '../domain/mastery';
import type {
  Answer,
  MasteryEstimate,
  PracticeAttempt,
  PracticeSession,
  Question,
  WrongItem,
} from '../api/generated';

const catalog = useCatalogStore();
const app = useAppStore();
const route = useRoute();
const router = useRouter();
const activePanel = ref('main');
const questionPreview = ref<HTMLElement>();
const searchedQuestion = ref(false);
let searchLoadSequence = 0;
let searchController: AbortController | undefined;
const searchCreationKeys = new Map<string, string>();

const type = ref<'daily' | 'weekly' | 'special' | 'professional'>('daily');
const difficulty = ref<'easy' | 'medium' | 'hard'>('medium');
const subjectId = ref('');
const knowledgeId = ref('');
const trees = ref<
  Record<string, Array<{ id: string; name: string; depth: number; parentId: string | null }>>
>({});
const session = ref<PracticeSession | null>(null);
const index = ref(0);
const picked = ref<string[]>([]);
const attempts = ref<Record<string, PracticeAttempt>>({});
const wrongItems = ref<WrongItem[]>([]);
const busy = ref(false);
const loadingSubjects = ref(false);
const errorText = ref('');
const activeRecommendationId = ref('');
const attemptIds = ref<Record<string, string>>({});
const viewedQuestionIds = ref<Record<string, boolean>>({});
const detailsOpen = ref(false);
const answerStartedAt = ref(Date.now());
usePageDwell('practice');

/** 单次掌握度快照，只保留反馈卡要显示的字段。 */
type MasterySnapshot = {
  percent: number;
  samples: number;
  weight: number | null;
  source: string;
  modelVersion: string;
};

/** 一题作答前后的掌握度对照，按题目 id 存，切回该题仍能看到。 */
type MasteryFeedback = {
  knowledgeId: string;
  name: string;
  before: MasterySnapshot | null;
  after: MasterySnapshot | null;
};

const masteryFeedback = ref<Record<string, MasteryFeedback>>({});

// 刷题页自己维护可练习的公共课列表，不能直接复用全局 catalog 中其它页面塞进来的单一学科。
const subjects = ref<Array<{ value: string; text: string }>>([]);
const professionalSubjects = ref<Array<{ value: string; text: string }>>([]);
const loadingProfessional = ref(false);
const professionalError = ref('');
const isProfessional = computed(() => type.value === 'professional');
/** 学科下拉中的“专业课”哨兵值；真实学科 id 是后端生成的 UUID。 */
const PROFESSIONAL_SUBJECT_VALUE = '__professional__';
const subjectChoice = computed({
  get: () => (isProfessional.value ? PROFESSIONAL_SUBJECT_VALUE : subjectId.value),
  set: (value: string) => {
    if (value === PROFESSIONAL_SUBJECT_VALUE) {
      type.value = 'professional';
      return;
    }
    if (isProfessional.value) type.value = 'daily';
    subjectId.value = value;
  },
});
const professionalDiscipline = computed(() => apiDiscipline(app.major?.discipline || ''));
const professionalSummary = computed(() => {
  if (!app.major) return '请先在个人主页选择报考专业';
  if (!professionalDiscipline.value)
    return `当前报考专业「${app.major.label || app.major.discipline}」暂无专业课考试科目`;
  if (loadingProfessional.value) return '正在加载专业课科目…';
  if (professionalError.value) return professionalError.value;
  if (!professionalSubjects.value.length) return '该专业类别暂无可练习的专业课科目';
  return `按个人主页报考专业生成：${professionalSubjects.value.map((item) => item.text).join('、')}`;
});
const knowledgePoints = computed(() => {
  // 只列叶子知识点：章节级节点在题库里没有题，选中后必然创建练习失败。
  const list = trees.value[subjectId.value] || [];
  const parents = new Set(list.map((n) => n.parentId).filter((id): id is string => Boolean(id)));
  return list.filter((n) => n.depth > 0 && !parents.has(n.id));
});
const question = computed<Question | null>(() => session.value?.questions[index.value] ?? null);
const attempt = computed(() => (question.value ? attempts.value[question.value.id] : undefined));
const answered = computed(() => Object.keys(attempts.value).length);
const total = computed(() => session.value?.questions.length ?? 0);
const correctCount = computed(() => Object.values(attempts.value).filter((a) => a.correct).length);
const feedback = computed(() =>
  question.value ? masteryFeedback.value[question.value.id] : undefined,
);
/** 答题造成的掌握度变化，单位是百分点；缺前值或后值时为 null。 */
const feedbackDelta = computed<number | null>(() => {
  const item = feedback.value;
  if (!item?.before || !item.after) return null;
  return item.after.percent - item.before.percent;
});

/** 掌握度模型版本按用户可读口径解释，避免直接展示内部算法标识。 */
function masteryVersionLabel(version?: string): string {
  return `依据：${modelVersionLabel(version)}`;
}

/** 把接口条目压成反馈卡需要的字段；掌握度为 null 的条目视为无证据。 */
function snapshot(item: MasteryEstimate | null): MasterySnapshot | null {
  if (!item || item.mastery === null || item.mastery === undefined) return null;
  return {
    percent: Math.round(Number(item.mastery) * 100),
    samples: item.sampleCount,
    weight: item.weight ?? null,
    source: item.source,
    modelVersion: item.modelVersion,
  };
}

/** 读取某知识点的当前掌握度；失败时返回 null，反馈卡自动降级而不是报错。 */
async function readMastery(
  knowledgeId: string,
): Promise<{ item: MasteryEstimate | null; name: string }> {
  try {
    const data = await execute('op139', { query: { subjectId: subjectId.value } });
    const items = (data.items || []) as MasteryEstimate[];
    const hit = items.find((x) => x.knowledgeId === knowledgeId) ?? null;
    return { item: hit, name: hit?.knowledgeName || '' };
  } catch {
    return { item: null, name: '' };
  }
}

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
  loadingSubjects.value = true;
  const resolved: Array<{ value: string; text: string }> = [];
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
          parentId: n.parentId ?? null,
        }));
        resolved.push({ value: tree.subjectId, text: item.label });
      } catch {
        // 单科加载失败不影响其它科目
      }
    }),
  );
  loadingSubjects.value = false;
  const order = new Map([
    ['数学', 0],
    ['英语', 1],
    ['政治', 2],
  ]);
  resolved.sort((a, b) => (order.get(a.text) ?? 9) - (order.get(b.text) ?? 9));
  subjects.value = Array.from(new Map(resolved.map((item) => [item.value, item])).values());
  const currentValid = subjects.value.some((item) => item.value === subjectId.value);
  if (!currentValid) subjectId.value = subjects.value[0]?.value ?? '';
  if (!knowledgeId.value || !knowledgePoints.value.some((item) => item.id === knowledgeId.value)) {
    knowledgeId.value = defaultKnowledge();
  }
}

/** 按个人主页选定专业所属类别读取共享专业课科目，取首科作为会话的学科锚点。 */
async function loadProfessionalSubjects() {
  professionalSubjects.value = [];
  professionalError.value = '';
  if (!professionalDiscipline.value) {
    professionalError.value = app.major
      ? `当前报考专业「${app.major.label || app.major.discipline}」暂无专业课考试科目`
      : '请先在个人主页选择报考专业';
    return;
  }
  loadingProfessional.value = true;
  try {
    const data = await execute('op031', {
      query: { discipline: professionalDiscipline.value },
    });
    const items = (data.items || []) as Array<{ id?: string; name?: string }>;
    professionalSubjects.value = items.flatMap((item) =>
      item.id && item.name ? [{ value: item.id, text: item.name }] : [],
    );
    if (!professionalSubjects.value.length)
      professionalError.value = '该专业类别暂无可练习的专业课科目';
  } catch (error) {
    professionalError.value =
      error instanceof ApiError ? error.message : '专业课科目加载失败，请稍后重试';
  } finally {
    loadingProfessional.value = false;
  }
}

async function start() {
  if (type.value === 'special' && !knowledgeId.value) {
    errorText.value = '专项训练需要先选择知识点，可在公共课学习页加载知识体系后重试。';
    return;
  }
  busy.value = true;
  errorText.value = '';
  try {
    let requestSubjectId = subjectId.value;
    if (isProfessional.value) {
      if (!professionalDiscipline.value) {
        errorText.value = professionalSummary.value;
        return;
      }
      if (!professionalSubjects.value.length) await loadProfessionalSubjects();
      if (!professionalSubjects.value.length) {
        errorText.value = professionalError.value || professionalSummary.value;
        return;
      }
      requestSubjectId = professionalSubjects.value[0]!.value;
    } else if (!requestSubjectId) {
      errorText.value = '请先从学科列表里选择学科（可在公共课学习页加载后回来）。';
      return;
    }
    session.value = await execute(
      'op043',
      {
        body: {
          type: type.value,
          subjectId: requestSubjectId,
          knowledgeId: type.value === 'special' ? knowledgeId.value : null,
          difficulty: difficulty.value,
        },
      },
      { key: uid() },
    );
    clearSearchRoute();
    index.value = 0;
    picked.value = [];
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
        subjectId: requestSubjectId,
        knowledgeId: type.value === 'special' ? knowledgeId.value || undefined : undefined,
      },
    );
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '创建练习失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

function clearSearchRoute() {
  searchLoadSequence++;
  searchController?.abort();
  searchedQuestion.value = false;
  if (route.query.questionId || route.query.sessionId) {
    const { questionId: _question, sessionId: _session, ...query } = route.query;
    void router.replace({ path: '/practice', query });
  }
}

async function loadSearchedQuestion(id: string) {
  const sequence = ++searchLoadSequence;
  searchController?.abort();
  searchController = new AbortController();
  const signal = searchController.signal;
  busy.value = true;
  errorText.value = '';
  session.value = null;
  activePanel.value = 'main';
  searchedQuestion.value = true;
  try {
    const resource = await globalSearchApi.detail('QUESTION', id, 'questions', '', signal);
    const selected = resource.data as unknown as Question;
    if (signal.aborted || sequence !== searchLoadSequence) return;
    const savedSession = route.query.sessionId;
    const next =
      typeof savedSession === 'string' && savedSession
        ? await execute('op044', { path: { id: savedSession } }, { signal })
        : await execute(
            'op043',
            {
              body: {
                type: 'daily',
                subjectId: selected.subjectId,
                knowledgeId: null,
                difficulty: selected.difficultyGrade ?? selected.difficulty,
                questionId: id,
              },
            },
            {
              key:
                searchCreationKeys.get(id) ??
                (() => {
                  const key = uid();
                  searchCreationKeys.set(id, key);
                  return key;
                })(),
              signal,
            },
          );
    if (signal.aborted || sequence !== searchLoadSequence) return;
    if (next.questions.length !== 1 || next.questions[0]?.versionId !== selected.versionId)
      throw new Error('练习会话与所选题目不一致，请从题目详情重新进入。');
    subjectId.value = next.subjectId;
    if (!subjects.value.some((item) => item.value === next.subjectId)) {
      catalog.add('subjectId', next.subjectId, '题目所属学科');
      subjects.value = [...subjects.value, { value: next.subjectId, text: '题目所属学科' }];
    }
    difficulty.value = next.difficulty;
    type.value = next.type;
    session.value = next;
    index.value = 0;
    picked.value = [];
    attempts.value = {};
    attemptIds.value = {};
    masteryFeedback.value = {};
    activeRecommendationId.value = '';
    detailsOpen.value = false;
    answerStartedAt.value = Date.now();
    await router.replace({
      path: '/practice',
      query: { ...route.query, questionId: id, sessionId: next.id },
    });
    await nextTick();
    knowledgeId.value = next.knowledgeId ?? '';
    questionPreview.value?.scrollIntoView({ block: 'start', behavior: 'smooth' });
    track(
      'practice_start',
      { practiceType: 'search', difficulty: next.difficulty },
      { source: 'practice', subjectId: next.subjectId, itemId: selected.id, itemType: 'question' },
    );
  } catch (failure) {
    if (!signal.aborted && sequence === searchLoadSequence)
      errorText.value =
        failure instanceof Error ? failure.message : '所选题目加载失败，请返回题目详情重试';
  } finally {
    if (sequence === searchLoadSequence) busy.value = false;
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
      : { kind: 'singleChoice', optionId: picked.value[0] };
  try {
    // 同一次提交失败重试时复用同一个 attemptId，后端据此幂等。
    const requestId = (attemptIds.value[q.id] ??= uid());
    const durationMs = Math.min(86400000, Math.max(0, Date.now() - answerStartedAt.value));
    const viewedExplanation = !!viewedQuestionIds.value[q.versionId];
    // 提交前先取一份掌握度，提交后再取一份，界面才能给出“这题让掌握度变了多少”。
    const beforeRead = await readMastery(q.knowledgeId);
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
    const afterRead = await readMastery(q.knowledgeId);
    masteryFeedback.value = {
      ...masteryFeedback.value,
      [q.id]: {
        knowledgeId: q.knowledgeId,
        name: afterRead.name || beforeRead.name || '本题知识点',
        before: snapshot(beforeRead.item),
        after: snapshot(afterRead.item),
      },
    };
    if (!result.correct) void loadWrongItems();
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '提交失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

function next() {
  if (!session.value) return;
  if (index.value < session.value.questions.length - 1) index.value += 1;
  picked.value = [];
  detailsOpen.value = false;
  answerStartedAt.value = Date.now();
}

function prev() {
  if (index.value > 0) index.value -= 1;
  picked.value = [];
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
  clearSearchRoute();
  session.value = nextSession;
  index.value = 0;
  picked.value = [];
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

/** 从看板实时推荐跳转过来：按 sessionId 恢复由 op147 创建的练习会话。 */
async function restoreSession(id: string) {
  busy.value = true;
  errorText.value = '';
  searchedQuestion.value = false;
  try {
    const next = await execute('op044', { path: { id } });
    if (!subjects.value.some((item) => item.value === next.subjectId))
      subjects.value = [...subjects.value, { value: next.subjectId, text: '推荐练习' }];
    subjectId.value = next.subjectId;
    difficulty.value = next.difficulty;
    type.value = next.type;
    session.value = next;
    index.value = 0;
    picked.value = [];
    attempts.value = {};
    attemptIds.value = {};
    masteryFeedback.value = {};
    detailsOpen.value = false;
    answerStartedAt.value = Date.now();
    activeRecommendationId.value = next.recommendationId || '';
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '推荐练习会话读取失败，请返回重试';
  } finally {
    busy.value = false;
  }
}

watch(subjectId, () => {
  knowledgeId.value = defaultKnowledge();
});
watch(type, (next) => {
  if (next === 'special' && !knowledgeId.value) knowledgeId.value = defaultKnowledge();
  if (next === 'professional') {
    void loadProfessionalSubjects();
    return;
  }
  if (subjectId.value && !subjects.value.some((item) => item.value === subjectId.value))
    subjectId.value = subjects.value[0]?.value ?? '';
});
watch(professionalDiscipline, () => {
  if (isProfessional.value) void loadProfessionalSubjects();
});

onMounted(async () => {
  const fromQuery = route.query.subjectId;
  if (typeof fromQuery === 'string' && fromQuery) subjectId.value = fromQuery;
  await loadSubjects();
  void loadWrongItems();
  if (typeof route.query.questionId === 'string' && route.query.questionId)
    void loadSearchedQuestion(route.query.questionId);
  else if (typeof route.query.sessionId === 'string' && route.query.sessionId)
    void restoreSession(route.query.sessionId);
});
watch(
  () => route.query.questionId,
  (value, previous) => {
    if (value === previous) return;
    if (typeof value === 'string' && value) void loadSearchedQuestion(value);
    else {
      searchLoadSequence++;
      searchController?.abort();
      searchedQuestion.value = false;
      busy.value = false;
    }
  },
);
onBeforeUnmount(() => {
  searchLoadSequence++;
  searchController?.abort();
});
</script>

<template>
  <WorkspacePanels
    v-model="activePanel"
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
              <span>刷题类型</span>
              <select v-model="type" aria-label="刷题类型">
                <option value="daily">每日一练</option>
                <option value="weekly">周测</option>
                <option value="special">专项训练</option>
                <option value="professional">专业课</option>
              </select>
            </label>
            <label class="field">
              <span>学科</span>
              <select v-model="subjectChoice" aria-label="学科">
                <option value="">请选择学科</option>
                <option :value="PROFESSIONAL_SUBJECT_VALUE">专业课</option>
                <option v-for="s in subjects" :key="s.value" :value="s.value">
                  {{ s.text }}
                </option>
              </select>
            </label>
            <label v-if="type === 'special'" class="field">
              <span>知识点</span>
              <select v-model="knowledgeId" :disabled="loadingSubjects || !knowledgePoints.length">
                <option value="" disabled>
                  {{
                    loadingSubjects
                      ? '正在加载知识点…'
                      : knowledgePoints.length
                        ? '请选择知识点'
                        : '暂无知识点'
                  }}
                </option>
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
          <p v-if="isProfessional" class="dash-notice">{{ professionalSummary }}</p>
          <p v-else-if="!subjects.length" class="dash-notice">
            {{ loadingSubjects ? '正在加载可选学科…' : '暂时没有可选学科，稍后重试或刷新页面。' }}
          </p>
          <p v-else class="dash-notice">
            公共课请选“学科”；考研专业课可在“学科”或“刷题类型”中选择“专业课”。题目与批改结果来自接口，答错会自动写入错题本。
          </p>
          <p v-if="searchedQuestion" class="dash-notice">正在练习从搜索结果选中的题目。</p>
          <p v-if="errorText" class="dash-error" role="alert">{{ errorText }}</p>
        </section>

        <section ref="questionPreview" class="card" aria-label="练习题目">
          <div class="card-heading">
            <h2>{{ session ? '题目' : '练习预览' }}</h2>
            <span class="muted small">
              {{ session ? `${index + 1} / ${total}` : '生成练习后开始作答' }}
            </span>
          </div>

          <div v-if="!session && searchedQuestion && busy" class="dash-empty" role="status">
            <h3>正在准备所选题目…</h3>
          </div>
          <div v-else-if="!session" class="dash-empty">
            <h3>还没有生成练习</h3>
            <p v-if="isProfessional">
              已按个人主页所选专业匹配专业课范围，点「生成练习」，题目会按难度从对应科目题库抽取。
            </p>
            <p v-else>选择学科与难度，点「生成练习」，题目会按难度从题库抽取。</p>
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

            <div
              v-if="attempt"
              class="dash-notice"
              :class="attempt.correct ? 'is-right' : 'is-wrong'"
            >
              <b>{{ attempt.correct ? '回答正确' : '回答错误' }}</b>
              · 得分 {{ attempt.score }} / {{ attempt.maxScore }}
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

            <div
              v-if="attempt && feedback && (feedback.before || feedback.after)"
              class="mastery-feedback"
              data-testid="practice-mastery-feedback"
            >
              <div class="mf-head">
                <span class="mf-title">本题知识点 · {{ feedback.name }}</span>
                <span v-if="feedback.after || feedback.before" class="mf-ver">
                  {{ masteryVersionLabel((feedback.after || feedback.before)?.modelVersion) }}
                </span>
              </div>
              <div class="mf-line">
                <template v-if="feedback.before && feedback.after">
                  <b class="mf-from">{{ feedback.before.percent }}%</b>
                  <span class="mf-arrow">→</span>
                  <b
                    class="mf-to"
                    :class="{ down: feedback.after.percent < feedback.before.percent }"
                  >
                    {{ feedback.after.percent }}%
                  </b>
                  <span
                    class="mf-delta"
                    :class="{ down: (feedbackDelta ?? 0) < 0, flat: feedbackDelta === 0 }"
                  >
                    {{
                      feedbackDelta === null
                        ? ''
                        : feedbackDelta === 0
                          ? '基本持平'
                          : `${feedbackDelta > 0 ? '+' : ''}${feedbackDelta} 个百分点`
                    }}
                  </span>
                </template>
                <template v-else-if="feedback.after">
                  <b class="mf-to">{{ feedback.after.percent }}%</b>
                  <span class="mf-delta flat">首次估算</span>
                </template>
                <template v-else>
                  <b class="mf-to flat">暂无可对照的掌握度</b>
                </template>
              </div>
              <div class="mf-meta">
                <span>{{
                  (feedback.after || feedback.before)?.source === 'model' ? '模型估算' : '融合估计'
                }}</span>
                <span v-if="feedback.after">
                  样本
                  {{ feedback.before ? feedback.before.samples : '—' }} →
                  {{ feedback.after.samples }}
                </span>
                <span
                  v-if="
                    feedback.after &&
                    feedback.after.weight !== null &&
                    feedback.after.weight !== undefined
                  "
                >
                  融合权重 {{ Math.round(feedback.after.weight * 100) }}%
                </span>
              </div>
              <p class="mf-note">
                掌握度按“答完这题之后，下一题答对的概率”估算，答对上升、答错下降。
              </p>
              <p
                v-if="
                  feedback.after &&
                  feedback.after.samples < 50 &&
                  Math.abs(feedbackDelta ?? 0) >= 15
                "
                class="mf-caveat"
              >
                该知识点目前只有
                {{ feedback.after.samples }} 条作答证据，单次作答影响偏大；证据累积后波动会收窄。
              </p>
            </div>

            <div class="question-actions">
              <button class="btn secondary" :disabled="index === 0" @click="prev">上一题</button>
              <button
                v-if="!attempt"
                class="btn"
                :disabled="busy || !picked.length"
                @click="submit"
              >
                提交答案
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
            <li>批改与解析来自接口，不理解时可在 AI 答疑追问。</li>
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
  background: var(--c-surface-soft);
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
  color: var(--c-accent-text);
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-border);
  border-radius: 999px;
  padding: 1px 8px;
}
.q-badge.is-bad {
  color: #b42318;
  background: #fef2f2;
  border-color: #fecaca;
}
.q-option.picked {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
}
.q-option.right {
  border-color: var(--c-accent-border);
  background: var(--c-accent-soft);
}
.q-option.wrong {
  border-color: #fecaca;
  background: #fef2f2;
}
.dash-notice.is-right {
  border-color: var(--c-accent-border);
  background: var(--c-accent-soft);
  color: var(--c-accent-text-strong);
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
/* 作答后的掌握度反馈：与页面卡片同底色同边框，只靠标题与数字强调 */
.mastery-feedback {
  margin-top: 12px;
  padding: 12px 14px;
  border: 1px solid var(--c-line);
  border-radius: 12px;
  background: #fff;
}
.mf-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 10px;
}
.mf-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-3);
}
.mf-ver {
  font-size: 10.5px;
  color: var(--c-muted);
  border: 1px solid var(--c-line-soft);
  border-radius: 999px;
  padding: 1px 8px;
  background: #fff;
}
.mf-line {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.mf-from {
  font-size: 15px;
  font-variant-numeric: tabular-nums;
  color: var(--c-muted);
  font-weight: 600;
}
.mf-arrow {
  color: var(--c-muted);
  font-size: 12px;
}
.mf-to {
  font-size: 22px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  color: var(--primary);
  font-weight: 700;
}
.mf-to.down {
  color: #b42318;
}
.mf-delta {
  font-size: 11.5px;
  font-variant-numeric: tabular-nums;
  color: var(--primary);
  background: var(--c-accent-soft);
  border-radius: 999px;
  padding: 2px 9px;
}
.mf-delta.down {
  color: #b42318;
  background: #fef2f2;
}
.mf-delta.flat {
  color: var(--c-muted);
  background: #f4f5f7;
}
.mf-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 8px;
  font-size: 10.5px;
  color: var(--c-muted);
  font-variant-numeric: tabular-nums;
}
.mf-note {
  margin: 6px 0 0;
  font-size: 10.5px;
  color: var(--c-muted);
  line-height: 1.6;
}
/* 小样本时单题影响偏大，主动说明，别让观众误读成模型不稳 */
.mf-caveat {
  margin: 6px 0 0;
  padding: 6px 9px;
  border-radius: 8px;
  background: var(--c-surface-soft);
  color: var(--c-muted);
  font-size: 10.5px;
  line-height: 1.6;
}
</style>
