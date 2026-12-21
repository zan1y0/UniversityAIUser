// 为练习页提供「推荐练习」：来源是后端已实现的 op140（GET /api/v1/analytics/recommendations）。
// 该接口按知识追踪掌握度与规则兜底给出推荐的knowledge点与依据，不依赖外部大模型；
// 点击推荐项时用 op043 按知识点创建一次专项练习。
<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { track, trackExposure } from '../composables/useBehaviorTracker';
import type { KnowledgeRecommendations, PracticeSession } from '../api/generated';

type Item = {
  knowledgeId: string;
  knowledgeName: string;
  questionStem: string;
  reason: string;
  confidence: number | null;
  source: string;
  modelVersion: string;
  mastery: number | null;
};

type Group = {
  subjectId: string;
  asOf: string;
  algorithmVersion: string;
  items: Item[];
};

const props = defineProps<{
  subjectId: string;
  knowledgeId?: string;
  kind?: string;
  attemptId?: string;
  source?: string;
  title?: string;
}>();
const emit = defineEmits<{ start: [session: PracticeSession]; ready: [id: string] }>();

const panel = ref<HTMLElement | null>(null);
const group = ref<Group | null>(null);
const loading = ref(false);
const note = ref('');
const starting = ref(false);
const startingId = ref('');
const sourceText: Record<string, string> = {
  model: '模型估计',
  blend: '模型混合',
  bandit: 'UCB 探索',
  greedy: '掌握度排序',
  rule: '规则兜底',
};
let exposedFor = '';

function percent(value: number | null): string {
  if (value === null || Number.isNaN(value)) return '置信度未知';
  return `置信度 ${Math.round(value * 100)}%`;
}

function reasonOf(item: Item): string {
  return item.reason || '掌握度较低的考点，建议先练';
}

/** 后端返回的 asOf 是 UTC 时间，直接截字符串会显示成凌晨，这里按本地时区格式化。 */
function asOfText(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value.slice(0, 16).replace('T', ' ');
  return date.toLocaleString('zh-CN', { hour12: false }).replace(/\//g, '-');
}

async function load() {  if (!props.subjectId) return;
  loading.value = true;
  note.value = '';
  group.value = null;
  try {
    const result = (await execute('op140', {
      query: { subjectId: props.subjectId },
    })) as unknown as KnowledgeRecommendations;
    const items: Item[] = (result.items ?? []).map((item) => ({
      knowledgeId: item.knowledgeId,
      knowledgeName: item.knowledgeName || item.questionStem || item.knowledgeId || '知识点',
      questionStem: item.questionStem || '',
      reason: item.reason?.message || '',
      confidence: item.confidence ?? null,
      source: item.source || 'rule',
      modelVersion: item.modelVersion || '',
      mastery: item.reason?.mastery ?? null,
    }));
    group.value = {
      subjectId: result.subjectId || props.subjectId,
      asOf: result.asOf || '',
      algorithmVersion: result.algorithmVersion || '',
      items,
    };
    if (!items.length) {
      note.value = '暂无可推荐的知识点；先完成几次练习，样本足够后会给出建议。';
      return;
    }
    emit('ready', props.subjectId);
    await nextTick();
    if (panel.value && exposedFor !== props.subjectId) {
      exposedFor = props.subjectId;
      trackExposure(panel.value, {
        source: props.source || 'recommendation',
        attemptId: props.attemptId,
        subjectId: props.subjectId,
        knowledgeId: items[0]?.knowledgeId,
        itemType: 'recommendation_group',
        props: { itemCount: items.length, algorithmVersion: group.value.algorithmVersion },
      });
    }
  } catch (error) {
    note.value =
      error instanceof ApiError && error.message
        ? error.message
        : '加载推荐失败，请稍后重试';
  } finally {
    loading.value = false;
  }
}

async function start(item: Item) {
  if (starting.value) return;
  const knowledge = item.knowledgeId || props.knowledgeId;
  if (!knowledge) {
    note.value = '这条推荐没有给出知识点，暂时无法直接开练。';
    return;
  }
  starting.value = true;
  startingId.value = item.knowledgeId;
  note.value = '';
  try {
    const session = (await execute(
      'op043',
      { body: { type: 'special', subjectId: props.subjectId, knowledgeId: knowledge, difficulty: 'medium' } },
      { key: crypto.randomUUID() },
    )) as unknown as PracticeSession;
    track('recommendation_click', { itemCount: group.value?.items.length ?? 0 }, {
      source: props.source || 'recommendation',
      attemptId: props.attemptId,
      subjectId: props.subjectId,
      knowledgeId: knowledge,
      itemType: 'knowledge',
    });
    emit('start', session);
  } catch (error) {
    note.value =
      error instanceof ApiError && error.message ? error.message : '创建推荐练习失败，请稍后重试';
  } finally {
    starting.value = false;
    startingId.value = '';
  }
}

watch(
  () => [props.subjectId, props.attemptId],
  () => void load(),
);
onMounted(() => void load());
// 把后端算法版本编码转成面向用户的中文说明，避免界面直接露出 empirical-correct-rate-v1 这类调试标识。
function algorithmLabel(version?: string): string {
  if (!version) return '智能推荐';
  if (version.startsWith('empirical-correct-rate')) return '依据：历史正确率';
  if (version.startsWith('dkt') || version.startsWith('gkt') || version.startsWith('kt-')) return '依据：知识点掌握模型';
  return '依据：智能学情分析';
}
</script>

<template>
  <section ref="panel" class="rec-card">
    <div class="rec-head">
      <div>
        <h3>{{ title || '为你推荐' }}</h3>
        <p class="rec-sub">依据最近作答与知识追踪掌握度给出建议，最多 10 条；点击即可开始专项练习。</p>
      </div>
      <span v-if="group?.algorithmVersion" class="rec-level">{{ algorithmLabel(group.algorithmVersion) }}</span>
    </div>

    <p v-if="loading" class="rec-pending"><span class="rec-dot" />正在获取推荐…</p>
    <p v-if="note" class="rec-note">{{ note }}</p>

    <ol v-if="group && group.items.length" class="rec-list">
      <li v-for="(item, index) in group.items" :key="item.knowledgeId">
        <button class="rec-item" :disabled="starting" @click="start(item)">
          <span class="rec-index">{{ index + 1 }}</span>
          <span class="rec-body">
            <b>{{ item.knowledgeName }}</b>
            <span class="rec-meta">
              <span class="tag">{{ sourceText[item.source] || item.source }}</span>
              <span class="muted small">{{ percent(item.confidence) }}</span>
              <span v-if="item.questionStem" class="muted small">{{ item.questionStem }}</span>
            </span>
            <span class="muted small">{{ reasonOf(item) }}</span>
          </span>
          <span v-if="startingId === item.knowledgeId" class="muted small">正在创建…</span>
        </button>
      </li>
    </ol>

    <div v-if="group && group.items.length" class="rec-actions">
      <span class="muted small">掌握度会随新的作答结果更新</span>
    </div>
    <p v-if="group?.asOf" class="muted small rec-actions">
      数据截止 {{ asOfText(group.asOf) }}
    </p>
  </section>
</template>

<style scoped>
.rec-card {
  margin-top: 14px;
  padding: 14px 16px;
  border: 1px solid #f8eae2;
  border-radius: 14px;
  background: linear-gradient(135deg, #f8faff 0%, #fff 60%);
}
.rec-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.rec-head h3 {
  margin: 0;
  font-size: 14px;
  color: #824826;
}
.rec-sub {
  margin: 3px 0 0;
  font-size: 11.5px;
  color: #80786b;
}
.rec-level {
  flex: 0 0 auto;
  font-size: 10.5px;
  color: #c46731;
  background: #eef2ff;
  border: 1px solid #f4ded1;
  border-radius: 999px;
  padding: 2px 9px;
}
.rec-pending {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 12px 0 0;
  font-size: 12.5px;
  color: #c46731;
}
.rec-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #cf7541;
  animation: rec-pulse 1s ease-in-out infinite;
}
@keyframes rec-pulse {
  50% {
    opacity: 0.25;
  }
}
.rec-reason {
  margin: 10px 0 8px;
  font-size: 12.5px;
  line-height: 1.65;
  color: #49453f;
}
.rec-note {
  margin: 10px 0 0;
  font-size: 12px;
  color: #92400e;
}
.rec-list {
  list-style: none;
  margin: 10px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.rec-item {
  display: flex;
  gap: 10px;
  width: 100%;
  padding: 9px 10px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
  text-align: left;
  cursor: pointer;
}
.rec-item:hover {
  border-color: #ecc9b5;
  background: #f8faff;
}
.rec-item:disabled {
  cursor: progress;
}
.rec-index {
  flex: 0 0 auto;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #eef2ff;
  color: #c46731;
  font-size: 11px;
  display: grid;
  place-items: center;
}
.rec-body {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}
.rec-body b {
  font-size: 12.5px;
  font-weight: 500;
  line-height: 1.6;
  color: #1f1d19;
}
.rec-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.tag.related {
  color: #92400e;
  background: #fffbeb;
  border-color: #fde68a;
}
.rec-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 10px 0 0;
}
</style>
