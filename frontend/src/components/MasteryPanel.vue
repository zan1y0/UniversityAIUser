<script setup lang="ts">
import { computed } from 'vue';
import type { MasteryEstimate } from '../api/generated';
import {
  evidencedCount,
  knowledgeLabel,
  masteryBandText,
  masteryDegradedLabel,
  masteryPanelState,
  masteryPercent,
  masterySourceLabel,
  masteryText,
  masteryTone,
  modelVersionLabel,
} from '../domain/mastery';

const props = defineProps<{
  items: MasteryEstimate[] | null;
  loading: boolean;
  error: string;
  algorithmVersion?: string;
}>();
defineEmits<{ retry: [] }>();

const state = computed(() =>
  masteryPanelState({ loading: props.loading, error: props.error, items: props.items }),
);
const list = computed(() => props.items || []);
const evidenced = computed(() => evidencedCount(list.value));

function width(item: MasteryEstimate): string {
  const percent = masteryPercent(item.mastery);
  return `${percent === null ? 0 : percent}%`;
}
</script>

<template>
  <section class="card">
    <div class="card-heading">
      <h2>知识点掌握度</h2>
      <span class="muted small">
        {{
          state === 'ready'
            ? `${evidenced} / ${list.length} 个知识点有作答证据`
            : '来自知识追踪推理接口'
        }}
      </span>
    </div>

    <div v-if="state === 'loading'" class="mp-state">正在估算掌握度…</div>

    <div v-else-if="state === 'error'" class="mp-state mp-state-error" role="alert">
      <p>{{ error }}</p>
      <button class="btn secondary" type="button" @click="$emit('retry')">重新估算</button>
    </div>

    <div v-else-if="state === 'empty'" class="mp-state">
      <b>还没有加载知识点</b>
      <p>先在「公共课学习」里加载学科知识体系，这里会按知识点显示掌握度。</p>
    </div>

    <div v-else-if="state === 'no-evidence'" class="mp-state">
      <b>这些知识点暂无作答证据</b>
      <p>掌握度需要先有作答样本；没有证据的知识点不会被估算成 0。</p>
    </div>

    <ul v-else class="mp-list">
      <li
        v-for="item in list"
        :key="item.knowledgeId"
        class="mp-row"
        :class="`tone-${masteryTone(item)}`"
        data-testid="mastery-row"
      >
        <div class="mp-head">
          <span class="mp-name">{{ knowledgeLabel(item) }}</span>
          <span class="mp-value">{{ masteryText(item) }}</span>
        </div>
        <div class="mp-track" aria-hidden="true">
          <i :style="{ width: width(item) }"></i>
        </div>
        <div class="mp-meta">
          <span class="mp-badge">{{ masterySourceLabel(item.source) }}</span>
          <span v-if="item.source !== 'rule' && masteryDegradedLabel(item.source)" class="mp-badge mp-badge-warn">
            {{ masteryDegradedLabel(item.source) }}
          </span>
          <span v-if="masteryBandText(item)" class="mp-note">{{ masteryBandText(item) }}</span>
          <span class="mp-note">样本 {{ item.sampleCount }}</span>
          <span v-if="item.weight !== null && item.weight !== undefined" class="mp-note">
            融合权重 {{ Math.round(item.weight * 100) }}%
          </span>
        </div>
      </li>
    </ul>

    <p v-if="algorithmVersion" class="muted small mp-foot">
      估算依据：{{ modelVersionLabel(algorithmVersion) }}
    </p>
  </section>
</template>

<style scoped>
.mp-state {
  padding: 18px 4px;
  color: var(--c-muted);
  font-size: 12px;
  line-height: 1.6;
}
.mp-state b {
  display: block;
  color: var(--c-text-3);
  font-size: 13px;
  margin-bottom: 4px;
}
.mp-state-error p {
  color: #b42318;
  margin-bottom: 8px;
}
.mp-list {
  list-style: none;
  padding: 0;
  margin: 0;
}
.mp-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 0;
  border-bottom: 1px dashed var(--c-line-soft);
}
.mp-row:last-child {
  border-bottom: 0;
}
.mp-head {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
}
.mp-name {
  color: var(--c-text-3);
  font-weight: 600;
}
.mp-value {
  font-variant-numeric: tabular-nums;
  color: var(--primary);
  font-weight: 700;
}
.mp-track {
  height: 5px;
  background: var(--c-line-soft);
  border-radius: 3px;
  overflow: hidden;
}
.mp-track i {
  display: block;
  height: 100%;
  background: var(--primary);
  border-radius: 3px;
  transition: width 0.5s ease;
}
.mp-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  font-size: 10.5px;
  color: var(--c-muted);
}
.mp-badge {
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--c-accent-soft);
  color: var(--primary);
}
.mp-badge-warn {
  background: #fef3c7;
  color: #92400e;
}
.mp-note {
  font-variant-numeric: tabular-nums;
}
/* weight 偏低：模型占比很小，弱化整行，避免把融合值误读成模型定论。 */
.mp-row.tone-weak .mp-value,
.mp-row.tone-weak .mp-track i {
  opacity: 0.62;
}
.mp-row.tone-muted .mp-value {
  color: var(--c-muted);
  font-weight: 500;
}
.mp-row.tone-muted .mp-track i {
  background: var(--c-line-soft);
}
.mp-foot {
  margin-top: 8px;
}
</style>
