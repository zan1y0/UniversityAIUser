<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { track, trackExposure } from '../composables/useBehaviorTracker';
import type { PracticeSession } from '../api/generated';

type Item = {
  id: string;
  versionId: string;
  stem: string;
  options: Array<{ id: string; text: string }>;
  kind: string;
  difficulty: string;
  difficultyGrade: string;
  knowledgeId: string;
  knowledgeName: string;
  related: boolean;
  reason: string;
};

type Group = {
  recommendationId: string;
  attemptId: string | null;
  pending: boolean;
  ready: boolean;
  subjectId: string;
  knowledgeId: string;
  knowledgeName: string;
  kind: string;
  level: number;
  targetDifficulty: string;
  reason: string;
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
const emit = defineEmits<{ start: [session: PracticeSession]; ready: [recommendationId: string] }>();

const panel = ref<HTMLElement | null>(null);
const group = ref<Group | null>(null);
const loading = ref(false);
const pending = ref(false);
const note = ref('');
const starting = ref(false);
const difficultyText: Record<string, string> = { easy: '基础', medium: '中等', hard: '困难' };
let exposedFor = '';

function sleep(ms: number) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function load() {
  if (!props.subjectId) return;
  loading.value = true;
  note.value = '';
  pending.value = false;
  group.value = null;
  try {
    let result = (await execute('op144', {
      query: {
        subjectId: props.subjectId,
        ...(props.knowledgeId ? { knowledgeId: props.knowledgeId } : {}),
        ...(props.kind ? { kind: props.kind } : {}),
        ...(props.attemptId ? { attemptId: props.attemptId } : {}),
        limit: 3,
      },
    })) as Group;

    // Flink 还没处理刚提交的作答：有界重试状态接口，避免把上一组结果当成这一组。
    if (result.pending) {
      pending.value = true;
      for (let i = 0; i < 8; i++) {
        await sleep(900);
        const status = (await execute('op145', {
          query: {
            subjectId: props.subjectId,
            ...(props.attemptId ? { attemptId: props.attemptId } : {}),
          },
        })) as { ready: boolean };
        if (status.ready) {
          result = (await execute('op144', {
            query: {
              subjectId: props.subjectId,
              ...(props.knowledgeId ? { knowledgeId: props.knowledgeId } : {}),
              ...(props.kind ? { kind: props.kind } : {}),
              ...(props.attemptId ? { attemptId: props.attemptId } : {}),
              limit: 3,
            },
          })) as Group;
          break;
        }
      }
      pending.value = result.pending;
      if (result.pending) note.value = '推荐仍在更新，你可以稍后刷新，或先继续当前练习。';
    }

    group.value = result;
    if (!result.pending) emit('ready', result.recommendationId);
    if (result.items.length) {
      await nextTick();
      if (panel.value && exposedFor !== result.recommendationId) {
        exposedFor = result.recommendationId;
        trackExposure(panel.value, {
          source: props.source || 'recommendation',
          recommendationId: result.recommendationId,
          attemptId: props.attemptId,
          subjectId: result.subjectId,
          knowledgeId: result.knowledgeId,
          kind: result.kind,
          difficulty: result.targetDifficulty,
          itemType: 'recommendation_group',
          props: { itemCount: result.items.length },
        });
      }
    }
  } catch (error) {
    note.value = error instanceof ApiError ? error.message : '加载推荐失败，请稍后重试';
  } finally {
    loading.value = false;
  }
}

async function start(next?: Item) {
  if (!group.value || starting.value) return;
  starting.value = true;
  note.value = '';
  try {
    // 推荐组事件既走后端 op146 留下可追踪记录，也带 recommendationId 进入统一行为流。
    const sid = sessionStorage.getItem('kaoyan.behavior.session') || crypto.randomUUID();
    sessionStorage.setItem('kaoyan.behavior.session', sid);
    await execute('op146', {
      path: { id: group.value.recommendationId },
      body: {
        eventType: 'click',
        itemId: next?.id || group.value.items[0]?.id,
        sessionId: sid,
      },
    }, { key: crypto.randomUUID() });
    track('recommendation_click', { itemCount: group.value.items.length }, {
      source: props.source || 'recommendation',
      recommendationId: group.value.recommendationId,
      attemptId: props.attemptId,
      itemId: next?.id || group.value.items[0]?.id,
      itemType: 'question',
      subjectId: group.value.subjectId,
      knowledgeId: group.value.knowledgeId,
      kind: group.value.kind,
      difficulty: group.value.targetDifficulty,
    });
    const session = (await execute('op147', { path: { id: group.value.recommendationId } }, {
      key: crypto.randomUUID(),
    })) as PracticeSession;
    emit('start', session);
  } catch (error) {
    note.value = error instanceof ApiError ? error.message : '创建推荐练习失败，请稍后重试';
  } finally {
    starting.value = false;
  }
}

watch(
  () => [props.subjectId, props.knowledgeId, props.kind, props.attemptId],
  () => void load(),
);
onMounted(() => void load());
</script>

<template>
  <section ref="panel" class="rec-card">
    <div class="rec-head">
      <div>
        <h3>{{ title || '为你推荐' }}</h3>
        <p class="rec-sub">依据最近作答与 Flink 实时掌握状态生成，最多 3 道。</p>
      </div>
      <span v-if="group" class="rec-level">
        当前 {{ difficultyText[group.targetDifficulty] || group.targetDifficulty }}层
      </span>
    </div>

    <p v-if="loading || pending" class="rec-pending">
      <span class="rec-dot" />{{ pending ? '正在更新推荐…' : '正在获取推荐…' }}
    </p>
    <p v-if="note" class="rec-note">{{ note }}</p>

    <template v-if="group && !pending">
      <p v-if="group.items.length" class="rec-reason">{{ group.reason }}</p>
      <p v-else class="rec-note">{{ group.reason }}</p>
      <ol v-if="group.items.length" class="rec-list">
        <li v-for="(item, index) in group.items" :key="item.versionId">
          <button class="rec-item" @click="start(item)">
            <span class="rec-index">{{ index + 1 }}</span>
            <span class="rec-body">
              <b>{{ item.stem }}</b>
              <span class="rec-meta">
                <span class="tag">{{ difficultyText[item.difficulty] || item.difficulty }}</span>
                <span v-if="item.related" class="tag related">相关练习</span>
                <span class="muted small">{{ item.knowledgeName }}</span>
              </span>
            </span>
          </button>
        </li>
      </ol>
      <div v-if="group.items.length" class="rec-actions">
        <button class="btn" :disabled="starting" @click="start()">
          {{ starting ? '正在创建…' : '练习同类题' }}
        </button>
        <span class="muted small">作答后推荐会随新表现更新</span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.rec-card {
  margin-top: 14px;
  padding: 14px 16px;
  border: 1px solid #dbe4ff;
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
  color: #1e3a8a;
}
.rec-sub {
  margin: 3px 0 0;
  font-size: 11.5px;
  color: #6b7280;
}
.rec-level {
  flex: 0 0 auto;
  font-size: 10.5px;
  color: #1d4ed8;
  background: #eef2ff;
  border: 1px solid #c7d2fe;
  border-radius: 999px;
  padding: 2px 9px;
}
.rec-pending {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 12px 0 0;
  font-size: 12.5px;
  color: #1d4ed8;
}
.rec-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #2563eb;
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
  color: #374151;
}
.rec-note {
  margin: 10px 0 0;
  font-size: 12px;
  color: #92400e;
}
.rec-list {
  list-style: none;
  margin: 0;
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
  border-color: #a5b4fc;
  background: #f8faff;
}
.rec-index {
  flex: 0 0 auto;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #eef2ff;
  color: #1d4ed8;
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
  color: #111827;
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
  margin-top: 10px;
}
</style>
