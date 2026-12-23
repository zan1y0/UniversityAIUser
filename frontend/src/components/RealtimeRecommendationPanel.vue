<script setup lang="ts">
/**
 * 文件说明：看板「实时推荐题组」面板，读取 Flink 输出的推荐状态（op144），
 * 记录推荐曝光/点击（op146）并支持把推荐组转成练习会话（op147）。
 */
import { onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { execute } from '../api/contract';
import { track } from '../composables/useBehaviorTracker';
import type { PracticeRecommendationBatch } from '../api/generated';

const props = defineProps<{ subjectId: string; refreshKey?: number }>();
const router = useRouter();

const batch = ref<PracticeRecommendationBatch | null>(null);
const loading = ref(false);
const error = ref('');
const starting = ref(false);
const startError = ref('');
const exposed = new Set<string>();
let sequence = 0;

const difficultyText: Record<string, string> = { easy: '基础', medium: '中等', hard: '困难' };

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** 曝光只按推荐组记一次，避免刷新或切回标签页重复计数。 */
function recordExposure(data: PracticeRecommendationBatch): void {
  const id = data.recommendationId;
  if (!id || exposed.has(id) || !data.items?.length) return;
  exposed.add(id);
  track(
    'recommendation_exposure',
    { recommendationId: id, itemCount: data.items.length, source: 'dashboard' },
    { recommendationId: id, subjectId: props.subjectId, knowledgeId: data.knowledgeId || undefined },
  );
  for (const item of data.items) {
    void execute('op146', { path: { id }, body: { eventType: 'exposure', itemId: item.id } }).catch(() => {
      /* 曝光回执失败不影响展示，行为埋点队列会兜底重试。 */
    });
  }
}

async function load(): Promise<void> {
  const run = ++sequence;
  startError.value = '';
  if (!props.subjectId) {
    batch.value = null;
    error.value = '';
    loading.value = false;
    return;
  }
  loading.value = true;
  error.value = '';
  try {
    let data = await execute('op144', { query: { subjectId: props.subjectId, limit: 3 } });
    // Flink 还没处理完时按 retryAfterMs 短轮询，最多等 3 次，和练习页的 pending 口径一致。
    for (let i = 0; data.pending && i < 3; i++) {
      await sleep(Math.max(200, data.retryAfterMs || 800));
      if (run !== sequence) return;
      data = await execute('op144', { query: { subjectId: props.subjectId, limit: 3 } });
    }
    if (run !== sequence) return;
    batch.value = data;
    recordExposure(data);
  } catch (e) {
    if (run !== sequence) return;
    batch.value = null;
    error.value = e instanceof Error ? e.message : '实时推荐读取失败';
  } finally {
    if (run === sequence) loading.value = false;
  }
}

async function startBatch(): Promise<void> {
  const id = batch.value?.recommendationId;
  if (!id || starting.value) return;
  starting.value = true;
  startError.value = '';
  try {
    await execute('op146', { path: { id }, body: { eventType: 'click' } });
    track(
      'recommendation_click',
      { recommendationId: id, source: 'dashboard' },
      { recommendationId: id, subjectId: props.subjectId },
    );
    const session = await execute('op147', { path: { id } });
    await router.push({ path: '/practice', query: { sessionId: session.id, subjectId: session.subjectId } });
  } catch (e) {
    startError.value = e instanceof Error ? e.message : '创建练习失败，请稍后重试';
  } finally {
    starting.value = false;
  }
}

watch(() => props.subjectId, () => void load());
watch(() => props.refreshKey, () => void load());
onMounted(() => void load());
</script>

<template>
  <section class="card realtime-recommend">
    <div class="card-heading">
      <h2>实时推荐题组</h2>
      <span class="tag">Flink 实时计算</span>
    </div>
    <p class="muted small">
      依据最近答题的实时状态给出下一组练习；连续独立答对会升级难度，答错先补基础题。
    </p>

    <div v-if="!subjectId" class="dash-empty-compact">请先在上方选择学科。</div>
    <div v-else-if="loading" class="dash-empty-compact">正在读取实时推荐…</div>
    <div v-else-if="error" class="notice">
      {{ error }}
      <button class="text-btn small" type="button" @click="load">重试</button>
    </div>
    <template v-else-if="batch">
      <p v-if="batch.pending" class="realtime-pending" role="status">
        {{ batch.reason || '正在更新推荐' }}（Flink 正在处理最近一次作答，稍后自动刷新）
      </p>
      <template v-else-if="batch.items.length">
        <p class="realtime-reason">{{ batch.reason || '为你推荐的下一组练习' }}</p>
        <ol class="realtime-list">
          <li v-for="(item, index) in batch.items" :key="item.id" class="realtime-item">
            <span class="realtime-index">{{ index + 1 }}</span>
            <div class="realtime-body">
              <p class="realtime-stem">{{ item.stem }}</p>
              <p class="muted small">
                {{ item.knowledgeName || '知识点练习' }} ·
                {{ difficultyText[item.difficulty] || item.difficulty }}
                <span v-if="item.related" class="realtime-related">相关练习</span>
              </p>
            </div>
          </li>
        </ol>
        <p v-if="startError" class="dl-error">{{ startError }}</p>
        <button class="btn" type="button" :disabled="starting" @click="startBatch">
          {{ starting ? '正在创建练习…' : '练习这组题' }}
        </button>
        <span v-if="batch.stateVersion" class="muted small"> 状态版本 v{{ batch.stateVersion }}</span>
      </template>
      <div v-else class="dash-empty-compact">{{ batch.reason || '暂时没有可推荐的题目，先去做几道练习题。' }}</div>
    </template>
  </section>
</template>

<style scoped>
.realtime-list {
  list-style: none;
  margin: 12px 0;
  padding: 0;
  display: grid;
  gap: 8px;
}
.realtime-item {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 10px 12px;
  border: 1px solid #f0ebe4;
  border-radius: 10px;
}
.realtime-index {
  width: 22px;
  height: 22px;
  flex: none;
  border-radius: 50%;
  background: #f4eeeb;
  color: #a57051;
  font-size: 12px;
  line-height: 22px;
  text-align: center;
}
.realtime-stem {
  margin: 0 0 4px;
  font-size: 14px;
  line-height: 1.5;
}
.realtime-reason {
  margin: 10px 0 0;
  font-size: 13px;
  color: #80786b;
}
.realtime-pending {
  margin: 10px 0;
  color: #a57051;
  font-size: 13px;
}
.realtime-related {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #f4eeeb;
  color: #a57051;
  font-size: 11px;
}
</style>