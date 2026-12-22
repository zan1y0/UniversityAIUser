<script setup lang="ts">
import { computed } from 'vue';
import type { KnowledgeRecommendation } from '../api/generated';
import {
  masteryDegradedLabel,
  masterySourceLabel,
  recommendationConfidence,
  recommendationKnowledgeLabel,
  recommendationLink,
  recommendationReason,
  recommendationTitle,
} from '../domain/mastery';

const props = defineProps<{
  items: KnowledgeRecommendation[] | null;
  loading: boolean;
  error: string;
  subjectId: string;
}>();
defineEmits<{ retry: [] }>();

const state = computed(() => {
  if (props.loading) return 'loading';
  if (props.error) return 'error';
  return (props.items || []).length ? 'ready' : 'empty';
});
const list = computed(() => props.items || []);
</script>

<template>
  <section class="card">
    <div class="card-heading">
      <h2>推荐练习</h2>
      <span class="muted small">
        {{ state === 'ready' ? `按掌握度排出的 ${list.length} 道题` : '来自知识追踪推荐接口' }}
      </span>
    </div>

    <div v-if="state === 'loading'" class="rl-state">正在获取推荐…</div>

    <div v-else-if="state === 'error'" class="rl-state rl-state-error" role="alert">
      <p>{{ error }}</p>
      <button class="btn secondary" type="button" @click="$emit('retry')">重新获取</button>
    </div>

    <div v-else-if="state === 'empty'" class="rl-state">
      <b>暂时没有推荐题目</b>
      <p>先完成一组练习，系统会按掌握度和近几次作答结果安排下一批题。</p>
    </div>

    <ul v-else class="rl-list">
      <li v-for="(item, index) in list" :key="item.questionVersionId" class="rl-item">
        <RouterLink :to="recommendationLink(subjectId, item)" class="rl-link">
          <span class="rl-rank">{{ item.rank ?? index + 1 }}</span>
          <span class="rl-body">
            <span class="rl-title">{{ recommendationTitle(item) }}</span>
            <span v-if="recommendationKnowledgeLabel(item)" class="rl-knowledge">
              {{ recommendationKnowledgeLabel(item) }}
            </span>
            <span class="rl-reason">{{ recommendationReason(item) }}</span>
            <span class="rl-meta">
              <span class="rl-badge">{{ masterySourceLabel(item.source) }}</span>
              <span v-if="item.source !== 'rule' && masteryDegradedLabel(item.source)" class="rl-badge rl-badge-warn">
                {{ masteryDegradedLabel(item.source) }}
              </span>
              <span v-if="recommendationConfidence(item)" class="rl-note">
                {{ recommendationConfidence(item) }}
              </span>
              <span v-if="item.ucbScore !== null && item.ucbScore !== undefined" class="rl-note">
                UCB {{ item.ucbScore.toFixed(2) }}
              </span>
            </span>
          </span>
        </RouterLink>
      </li>
    </ul>

    <p class="muted small rl-foot">点击任一题会带着知识点跳到练习页，按该知识点出专项训练。</p>
  </section>
</template>

<style scoped>
.rl-state {
  padding: 18px 4px;
  color: var(--c-muted);
  font-size: 12px;
  line-height: 1.6;
}
.rl-state b {
  display: block;
  color: var(--c-text-3);
  font-size: 13px;
  margin-bottom: 4px;
}
.rl-state-error p {
  color: #b42318;
  margin-bottom: 8px;
}
.rl-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rl-link {
  display: grid;
  grid-template-columns: 26px minmax(0, 1fr);
  gap: 10px;
  align-items: start;
  padding: 9px 10px;
  border-radius: 10px;
  border: 1px solid var(--c-line-soft);
  text-decoration: none;
  color: inherit;
  transition: border-color 0.2s ease;
}
.rl-link:hover {
  border-color: var(--primary);
}
.rl-rank {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: var(--c-accent-soft);
  color: var(--primary);
  font-size: 11px;
  font-weight: 700;
}
.rl-body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.rl-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--c-text-3);
}
.rl-knowledge {
  font-size: 11px;
  color: var(--c-muted);
  opacity: 0.9;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}
.rl-reason {
  font-size: 11.5px;
  color: var(--c-muted);
  line-height: 1.5;
}
.rl-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  font-size: 10.5px;
  color: var(--c-muted);
}
.rl-badge {
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--c-accent-soft);
  color: var(--primary);
}
.rl-badge-warn {
  background: #fef3c7;
  color: #92400e;
}
.rl-note {
  font-variant-numeric: tabular-nums;
}
.rl-foot {
  margin-top: 8px;
}
</style>
