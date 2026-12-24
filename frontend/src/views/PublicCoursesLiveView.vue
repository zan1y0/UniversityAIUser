<script setup lang="ts">
// 【答辩】公共课页面：load() 调 op025 拉知识树，loadPoints() 并发三次 op027 拉高频/易错/背诵，explain() 调 op026 生成异步讲解。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { execute, waitJob } from '../api/contract';
import { ApiError } from '../api/client';
import type { KnowledgeNode } from '../api/generated';
import type { Subject as DomainSubject } from '../domain/types';
import { useAppStore } from '../stores/app';
import { useStudyStore } from '../stores/study';
import { useSpeech } from '../composables/useSpeech';
import AppIcon from '../components/AppIcon.vue';
import { fixedExplanation, FIXED_MODEL_VERSION } from '../data/fixed-explanations';

type ApiSubject = 'politics' | 'english' | 'math';
const subjects: { value: ApiSubject; label: string; local: DomainSubject }[] = [
  { value: 'math', label: '数学', local: '数学' },
  { value: 'english', label: '英语', local: '英语' },
  { value: 'politics', label: '政治', local: '政治' },
];
const pointTypes = [
  { value: 'highFrequency', label: '高频考点' },
  { value: 'errorProne', label: '易错点' },
  { value: 'memorize', label: '背诵点' },
] as const;

interface ExamPointItem {
  knowledgeId: string;
  title: string;
  type: string;
  content: string;
  sources: { title: string }[];
}
interface Explanation {
  kind: string;
  title: string;
  summary: string;
  steps: string[];
  hints: string[];
  method: string;
  modelVersion: string;
}

const app = useAppStore();
const study = useStudyStore();
const speech = useSpeech();

const subject = ref<ApiSubject>('math');
const examTypes: Record<ApiSubject, string> = { math: 'math1', english: 'english', politics: 'politics' };
const year = ref(2027);
const examType = computed(() => subject.value === 'politics' && year.value === 2026 ? '公共课' : examTypes[subject.value]);
const examTypeLabel = computed(() => {
  const value = examType.value;
  if (value === 'math1') return '数学一';
  if (value === 'english') return '英语';
  if (value === 'politics') return '政治';
  return value;
});
function explanationVersionLabel(version?: string): string {
  if (!version) return '智能讲解';
  if (version.startsWith('local-fixed')) return '本地预置讲解';
  return 'AI 生成讲解';
}
const years = computed(() => subject.value === 'politics' ? [2027, 2026] : [2027]);
const nodes = ref<KnowledgeNode[]>([]);
const points = ref<ExamPointItem[]>([]);
const pointType = ref<(typeof pointTypes)[number]['value']>('highFrequency');
const level = ref<'basic' | 'standard' | 'advanced'>('standard');
const explanation = ref<Explanation | null>(null);
const activeId = ref('');
const busy = ref(false);
const errorText = ref('');
const notice = ref('');
// 未配置大模型时，讲解改用本地固定内容；命中一次后后续不再重复请求后端。
const fixedOnly = ref(false);
const FIXED_NOTICE = '当前显示本地固定讲解，未调用 AI 模型；接入模型后会自动改为生成讲解。';
let explainController: AbortController | undefined;

const roots = computed(() => nodes.value.filter((n) => n.depth === 0));
const activeNode = computed(() => nodes.value.find((n) => n.id === activeId.value) ?? null);
// 章节（高等数学、线性代数等）下的知识点默认收住，点一下才展开，避免一屏塞满。
const expandedIds = ref<string[]>([]);
function isOpen(id: string): boolean {
  return expandedIds.value.includes(id);
}
function toggle(id: string) {
  expandedIds.value = isOpen(id)
    ? expandedIds.value.filter((item) => item !== id)
    : [...expandedIds.value, id];
}
const activePoints = computed(() =>
  points.value.filter((p) => p.knowledgeId === activeId.value && p.type === pointType.value),
);
const pointTotal = computed(() => points.value.length);

function childrenOf(id: string) {
  return nodes.value.filter((n) => n.parentId === id);
}
function tagOf(node: KnowledgeNode): string {
  if (node.depth === 0) return '章节';
  const own = points.value.find((p) => p.knowledgeId === node.id);
  if (!own) return '';
  return pointTypes.find((t) => t.value === own.type)?.label ?? '';
}
function localSubject(): DomainSubject {
  return subjects.find((s) => s.value === subject.value)?.local ?? '数学';
}
function done(node: KnowledgeNode): boolean {
  const children = childrenOf(node.id);
  if (!children.length) return study.state.completedUnits.includes(node.id);
  return children.every((child) => done(child));
}
function leafIds(id: string): string[] {
  const children = childrenOf(id);
  if (!children.length) return [id];
  return children.flatMap((child) => leafIds(child.id));
}
function remainingCount(node: KnowledgeNode): number {
  return leafIds(node.id).filter((id) => !study.state.completedUnits.includes(id)).length;
}
function rootChapterOf(node: KnowledgeNode): KnowledgeNode {
  let current = node;
  const seen = new Set<string>();
  while (current.parentId && !seen.has(current.id)) {
    const parent = nodes.value.find((n) => n.id === current.parentId);
    if (!parent) break;
    seen.add(current.id);
    current = parent;
  }
  return current;
}
function msg(error: unknown, fallback: string): string {
  if (error instanceof ApiError && error.message) return error.message;
  if (error instanceof Error && error.message) return error.message;
  return fallback;
}
// 后端未配置大模型时会明确给出这句；命中即改用本地固定讲解，而不是反复报错。
function modelMissing(error: unknown): boolean {
  return error instanceof Error && error.message.includes('尚未配置模型服务');
}
function fixed(node: KnowledgeNode) {
  const parent = node.parentId ? nodes.value.find((n) => n.id === node.parentId) : undefined;
  return fixedExplanation(node, level.value, parent?.name);
}
function uid(): string {
  return crypto.randomUUID();
}

async function loadPoints() {
  const lists = await Promise.all(
    pointTypes.map((t) =>
      execute('op027', { query: { subject: subject.value, type: t.value } })
        .then((r) => r.items)
        .catch(() => [] as ExamPointItem[]),
    ),
  );
  points.value = lists.flat();
}

async function load() {
  busy.value = true;
  errorText.value = '';
  notice.value = '';
  explanation.value = null;
  try {
    const tree = await execute('op025', {
      query: {
        subject: subject.value,
        examType: examType.value,
        year: Number(year.value),
      },
    });
    nodes.value = tree.nodes;
    activeId.value = tree.nodes[0]?.id ?? '';
    // 换科目或换年份后收起所有章节，保持默认收起的状态。
    expandedIds.value = [];
    await loadPoints();
  } catch (error) {
    errorText.value = msg(error, '知识体系读取失败，请稍后重试');
    nodes.value = [];
    points.value = [];
  } finally {
    busy.value = false;
  }
}

function changeSubject() {
  if (!years.value.includes(year.value)) year.value = 2027;
  void load();
}

function choose(node: KnowledgeNode) {
  activeId.value = node.id;
  explanation.value = fixedOnly.value ? fixed(node) : null;
  notice.value = fixedOnly.value ? FIXED_NOTICE : '';
  speech.stop();
}

async function explain() {
  const node = activeNode.value;
  if (!node) return;
  if (fixedOnly.value) {
    explanation.value = fixed(node);
    notice.value = FIXED_NOTICE;
    return;
  }
  busy.value = true;
  errorText.value = '';
  notice.value = '正在生成分层讲解…';
  explainController?.abort();
  const controller = new AbortController();
  explainController = controller;
  try {
    const accepted = await execute(
      'op026',
      { body: { knowledgeId: node.id, level: level.value, version: 1 } },
      { key: uid() },
    );
    const job = await waitJob(accepted.jobId, controller.signal, (current) => {
      const status = current.status === 'running' ? '生成中' : '排队中';
      notice.value = `讲解${status} · ${current.progress}%`;
    });
    const result = job as unknown as Explanation | null;
    if (result && result.kind === 'explanation') {
      explanation.value = result;
      notice.value = '';
      // 讲解生成时服务端会一起生成这个知识点的考点速记，重新拉取右侧列表。
      await loadPoints();
    } else {
      notice.value = '讲解已生成，但返回内容为空';
    }
  } catch (error) {
    if (controller.signal.aborted) return;
    if (modelMissing(error)) {
      fixedOnly.value = true;
      explanation.value = fixed(node);
      notice.value = FIXED_NOTICE;
      errorText.value = '';
    } else {
      errorText.value = msg(error, '讲解生成失败，请稍后重试');
      notice.value = '';
    }
  } finally {
    if (explainController === controller) {
      explainController = undefined;
      busy.value = false;
    }
  }
}

function markDone() {
  const node = activeNode.value;
  if (!node || childrenOf(node.id).length) return;
  if (study.state.completedUnits.includes(node.id)) {
    study.uncompleteUnit(node.id);
    app.notify('已取消学完标记');
    return;
  }
  study.completeUnit(node.id, localSubject(), 0);
  const chapter = rootChapterOf(node);
  if (chapter.id !== node.id && done(chapter)) {
    app.notify(`已标记为学完，章节「${chapter.name}」已全部学完`);
  } else {
    app.notify('已标记为学完，课程列表和详情中会显示“已学完”');
  }
}

function readAloud() {
  if (!explanation.value) return;
  if (speech.speaking.value) {
    speech.stop();
    return;
  }
  const text = [explanation.value.summary, ...explanation.value.steps].join('。');
  speech.speak(text);
}

onMounted(load);
onBeforeUnmount(() => explainController?.abort());
</script>

<template>
  <div class="pc-page">
    <section class="card units-card">
      <div class="card-heading">
        <h2>课程单元</h2>
        <span class="card-hint">共 {{ nodes.length }} 个知识点 · {{ pointTotal }} 条考点</span>
        <div class="top-filters">
          <select v-model="subject" class="subject-select" aria-label="科目" @change="changeSubject">
            <option v-for="s in subjects" :key="s.value" :value="s.value">{{ s.label }}</option>
          </select>
          <select v-model.number="year" class="subject-select" aria-label="招生年份" @change="load">
            <option v-for="y in years" :key="y" :value="y">{{ y }}</option>
          </select>
          <button class="text-btn" :disabled="busy" @click="load">刷新</button>
        </div>
      </div>

      <p v-if="errorText" class="dash-error">{{ errorText }}</p>

      <div v-if="!nodes.length" class="units-empty">
        <template v-if="busy">正在读取知识体系…</template>
        <template v-else-if="!errorText">还没有知识体系，换一个科目或年份再试。</template>
      </div>

      <div v-else class="units">
        <template v-for="node in roots" :key="node.id">
          <div
            class="unit"
            :class="{ active: node.id === activeId }"
            role="button"
            tabindex="0"
            @click="choose(node)"
            @keydown.enter="choose(node)"
          >
            <span class="unit-idx">{{ roots.indexOf(node) + 1 }}</span>
            <div class="unit-body">
              <p class="unit-title">
                {{ node.name }}
                <span class="tag">{{ tagOf(node) }}</span>
              </p>
              <p class="unit-meta">{{ childrenOf(node.id).length }} 个子知识点</p>
            </div>
            <span v-if="done(node)" class="done-chip">已学完</span>
            <button class="btn secondary unit-btn" @click.stop="choose(node)">查看</button>
          </div>

          <template v-for="child in childrenOf(node.id)" :key="child.id">
            <div
              class="unit child"
              :class="{ active: child.id === activeId }"
              role="button"
              tabindex="0"
              @click="choose(child)"
              @keydown.enter="choose(child)"
            >
              <span class="unit-idx"></span>
              <div class="unit-body">
                <p class="unit-title">
                  {{ child.name }}
                </p>
              </div>
              <span v-if="done(child)" class="done-chip">已学完</span>
              <button
                v-if="childrenOf(child.id).length"
                type="button"
                class="unit-toggle"
                :aria-expanded="isOpen(child.id)"
                :aria-controls="`points-${child.id}`"
                @click.stop="toggle(child.id)"
              >
                {{ childrenOf(child.id).length }} 个知识点
                <span class="unit-toggle__caret" aria-hidden="true">{{
                  isOpen(child.id) ? '▲' : '▼'
                }}</span>
              </button>
              <button class="btn secondary unit-btn" @click.stop="choose(child)">查看</button>
            </div>
            <ul v-if="childrenOf(child.id).length && isOpen(child.id)" :id="`points-${child.id}`" class="unit-points">
              <li v-for="leaf in childrenOf(child.id)" :key="leaf.id">
                <button
                  type="button"
                  class="unit-point"
                  :class="{ active: leaf.id === activeId }"
                  @click="choose(leaf)"
                >
                  <span class="unit-point__name">{{ leaf.name }}</span>
                  <span v-if="done(leaf)" class="done-chip">已学完</span>
                </button>
              </li>
            </ul>
          </template>
        </template>
      </div>

      <p class="units-note">章节下含子知识点，列表内滚动查看其余条目 · 数据来自知识体系接口</p>
    </section>

    <section v-if="activeNode" class="card reader-card">
      <div class="card-heading">
        <h2>{{ activeNode.name }}</h2>
        <div class="reader-tools">
          <select v-model="level" class="subject-select" aria-label="讲解层级">
            <option value="basic">入门</option>
            <option value="standard">标准</option>
            <option value="advanced">进阶</option>
          </select>
          <button class="btn" :disabled="busy" @click="explain">
            <AppIcon name="spark" :size="15" />生成分层讲解
          </button>
        </div>
      </div>

      <p class="reader-meta">
        <span v-if="tagOf(activeNode)" class="tag">{{ tagOf(activeNode) }}</span>
        <span>{{ subjects.find((s) => s.value === subject)?.label }}</span>
        <span>{{ examTypeLabel }} {{ year }}</span>
        <span v-if="done(activeNode)" class="done-chip">已学完</span>
        <span v-if="notice" class="reader-notice">{{ notice }}</span>
      </p>

      <div class="reader-grid">
        <div class="reader-main">
          <p class="block-title">分层讲解</p>

          <template v-if="explanation">
            <p class="summary">{{ explanation.summary }}</p>
            <ol class="explain-steps">
              <li v-for="(step, index) in explanation.steps" :key="index">{{ step }}</li>
            </ol>
            <p v-if="explanation.hints.length" class="explain-hint">
              提示：{{ explanation.hints.join('；') }}
            </p>
            <p class="explain-meta">{{ explanation.method }} · {{ explanationVersionLabel(explanation.modelVersion) }}</p>
            <p v-if="explanation.modelVersion === FIXED_MODEL_VERSION" class="explain-hint">
              这份讲解是本地预置的学习思路，没有调用 AI 模型，也不是针对你个人生成的；接入模型后会自动切换为生成讲解。
            </p>
          </template>
          <div v-else class="explain-empty">
            <p>尚未生成这个知识点的讲解。</p>
            <p>选择层级后点击右上角「生成分层讲解」，服务端大约需要几秒钟。</p>
          </div>

          <p class="explain-meta">讲解由服务端按知识点生成，仅供参考，不代表考试范围。</p>
        </div>

        <aside class="reader-side">
          <p class="block-title">本单元考点</p>
          <div class="point-tabs">
            <button
              v-for="t in pointTypes"
              :key="t.value"
              class="point-tab"
              :class="{ on: pointType === t.value }"
              @click="pointType = t.value"
            >
              {{ t.label }}
            </button>
          </div>
          <ul v-if="activePoints.length" class="point-list">
            <li v-for="p in activePoints" :key="p.knowledgeId + p.title">
              <b>{{ p.title }}</b>
              <span>{{ p.content }}</span>
            </li>
          </ul>
          <p v-else class="point-empty">这个知识点暂无该类型考点。</p>

<div class="reader-actions">
            <button v-if="!childrenOf(activeNode.id).length" class="btn secondary" @click="markDone">
              <AppIcon :name="done(activeNode) ? 'arrow' : 'check'" :size="15" />{{
                done(activeNode) ? '取消学完' : '标记已学完'
              }}
            </button>
            <button v-else class="btn secondary" type="button" disabled>
              <AppIcon :name="done(activeNode) ? 'check' : 'arrow'" :size="15" />{{
                done(activeNode)
                  ? '本章节已学完'
                  : `还差 ${remainingCount(activeNode)} 个知识点`
              }}
            </button>
            <button class="btn secondary" :disabled="!explanation" @click="readAloud">
              <AppIcon name="volume" :size="15" />{{
                speech.speaking.value ? '停止朗读' : '带读讲解'
              }}
            </button>
          </div>
          <p v-if="speech.error.value" class="inline-error">{{ speech.error.value }}</p>
          <p class="side-note">只记录本浏览器的学习进度，不参与真实成绩统计。</p>
        </aside>
      </div>
    </section>
  </div>
</template>

<style scoped>
.pc-page {
  display: grid;
  gap: 18px;
}
.card-hint {
  margin-right: auto;
  font-size: 11px;
  color: #7d8e9d;
}
.top-filters {
  display: flex;
  align-items: center;
  gap: 8px;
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
.text-btn {
  border: 0;
  background: none;
  font-size: 12px;
  color: var(--c-accent-dark, #6c6254);
  cursor: pointer;
}
.text-btn:disabled {
  color: #b3a49c;
  cursor: default;
}
.units-empty {
  margin-top: 8px;
  padding: 26px 0;
  border: 1px dashed #eee7e3;
  border-radius: 8px;
  text-align: center;
  font-size: 12px;
  color: #7d8e9d;
}
.units {
  margin-top: 8px;
  max-height: calc(62px * 4);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-right: 4px;
  scroll-snap-type: y mandatory;
  scrollbar-width: thin;
  scrollbar-color: transparent transparent;
}
.units:hover {
  scrollbar-color: rgba(178, 160, 150, 0.55) transparent;
}
.units::-webkit-scrollbar {
  width: 8px;
}
.units::-webkit-scrollbar-track {
  background: transparent;
}
.units::-webkit-scrollbar-thumb {
  background: transparent;
  border-radius: 8px;
}
.units:hover::-webkit-scrollbar-thumb {
  background: rgba(178, 160, 150, 0.55);
}
.unit {
  display: flex;
  align-items: center;
  gap: 14px;
  height: 62px;
  padding: 0 10px;
  border-radius: 8px;
  cursor: pointer;
  scroll-snap-align: start;
}
.unit + .unit {
  box-shadow: inset 0 1px 0 #f7f3f1;
}
.unit:hover {
  background: #fcfcfc;
}
.unit.active {
  background: #f7f1ee;
}
.unit.child {
  padding-left: 46px;
}
.unit-idx {
  width: 22px;
  font-size: 11px;
  color: #b3a49c;
  font-variant-numeric: tabular-nums;
}
.unit-body {
  min-width: 0;
  flex: 1;
}
.unit-title {
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: #3c372f;
}
.unit-meta {
  margin: 2px 0 0;
  font-size: 11.5px;
  color: #7d8e9d;
}
.unit-btn {
  flex: none;
  padding: 5px 12px;
  font-size: 12px;
}
.done-chip {
  flex: none;
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eef5e8;
  color: #48702b;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.6;
  white-space: nowrap;
}
/* 章节下知识点的折叠开关：默认收起，点开后展开知识点列表。 */
.unit-toggle {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 9px;
  font-size: 11.5px;
  color: #c46731;
  background: #eef2ff;
  border: 1px solid #f4ded1;
  border-radius: 999px;
  cursor: pointer;
}
.unit-toggle:hover {
  background: #f9ede6;
  border-color: #e4b295;
}
.unit-toggle__caret {
  font-size: 9px;
  line-height: 1;
}
.unit-points {
  margin: 0;
  padding: 4px 8px 6px 46px;
  list-style: none;
  background: #fcfcfc;
  border-radius: 8px;
  box-shadow: inset 0 1px 0 #f7f3f1;
}
.unit-point {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  padding: 7px 10px;
  font-size: 12px;
  color: #524d46;
  background: transparent;
  border: 0;
  border-radius: 6px;
  text-align: left;
  cursor: pointer;
}
.unit-point:hover {
  background: #f6f5f4;
}
.unit-point.active {
  background: #f7f1ee;
  color: #784527;
}
.unit-point__name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
}
.units-note {
  margin: 10px 0 0;
  padding-top: 10px;
  border-top: 1px dashed #f2ece9;
  font-size: 11px;
  color: #7d8e9d;
}
.reader-tools {
  display: flex;
  align-items: center;
  gap: 8px;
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
  color: var(--c-accent-dark, #6c6254);
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.reader-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 30px;
}
.block-title {
  margin: 0 0 8px;
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #6f8291;
}
.summary {
  margin: 0;
  padding: 14px 16px;
  border-radius: 8px;
  background: #f7fafc;
  font-size: 12.5px;
  line-height: 1.9;
  color: #4f4a42;
}
.explain-steps {
  margin: 10px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.9;
  color: #57524a;
}
.explain-hint {
  margin: 10px 0 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: #fdf6ec;
  font-size: 11.5px;
  line-height: 1.7;
  color: #8a5a1f;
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
  color: #b3a49c;
}
.point-tabs {
  display: flex;
  gap: 6px;
  margin-bottom: 10px;
}
.point-tab {
  padding: 3px 9px;
  border: 1px solid #f2ece9;
  border-radius: 999px;
  background: #fff;
  font-size: 11px;
  color: #6f8291;
  cursor: pointer;
}
.point-tab.on {
  border-color: var(--c-accent-border, #e8d9d0);
  background: var(--c-accent-soft, #f4eeeb);
  color: var(--c-accent-dark, #6c6254);
}
.point-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.point-list li {
  padding: 8px 0;
  border-top: 1px solid #f7f3f1;
  font-size: 12px;
  line-height: 1.75;
}
.point-list li:first-child {
  border-top: 0;
  padding-top: 0;
}
.point-list b {
  display: block;
  font-weight: 600;
  color: #3c372f;
}
.point-list span {
  color: #7d695e;
}
.point-empty {
  margin: 0;
  padding: 16px 0;
  font-size: 11.5px;
  color: #b3a49c;
}
.reader-actions {
  margin-top: 14px;
  display: flex;
  gap: 8px;
}
.reader-actions .btn {
  flex: 1;
  justify-content: center;
  padding: 6px 10px;
  font-size: 12px;
}
.side-note {
  margin: 10px 0 0;
  font-size: 10.5px;
  line-height: 1.7;
  color: #b3a49c;
}
.inline-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
@media (max-width: 1100px) {
  .reader-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
