<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAppStore } from '../stores/app';
import { useGlobalSearchStore } from '../stores/global-search';
import { searchResultRoute } from '../domain/search-routes';
import type { BizType } from '../api/global-search';
import AppIcon from '../components/AppIcon.vue';
import SearchHighlight from '../components/SearchHighlight.vue';

const route = useRoute(),
  router = useRouter(),
  app = useAppStore(),
  search = useGlobalSearchStore();
const tabs: { key: BizType | 'ALL'; label: string }[] = [
  { key: 'ALL', label: '全部' },
  { key: 'QUESTION', label: '题目' },
  { key: 'COURSE', label: '课程' },
  { key: 'ARTICLE', label: '文章' },
  { key: 'SCHOOL', label: '学校' },
  { key: 'MAJOR', label: '专业' },
];
const labels: Record<BizType, string> = {
  QUESTION: '题目',
  COURSE: '课程',
  ARTICLE: '文章',
  SCHOOL: '学校',
  MAJOR: '专业',
};
const keyword = ref(typeof route.query.q === 'string' ? route.query.q : '');
const active = computed(() => tabs.find((tab) => tab.key === route.query.type)?.key ?? 'ALL');
const submitted = computed(() => (typeof route.query.q === 'string' ? route.query.q.trim() : ''));
let delay: ReturnType<typeof setTimeout> | undefined;
let disposed = false;
//navigate() 会把关键词和分类保存到页面地址中，方便刷新和返回时恢复
function navigate(type: BizType | 'ALL' = active.value, replace = false) {
  clearTimeout(delay);
  const q = keyword.value.trim();
  const query = { ...(q ? { q } : {}), ...(type === 'ALL' ? {} : { type }) };
  if (q === submitted.value && type === active.value) {
    if (q) void search.load(q, type, false, true);
  } else
    void (replace
      ? router.replace({ path: '/search', query })
      : router.push({ path: '/search', query }));
}
watch(keyword, (value) => {
  clearTimeout(delay);
  if (value.trim() !== submitted.value) {
    search.cancel();
    delay = setTimeout(() => navigate(active.value, true), 400);
  }
});
//前端页面收集关键词，触发搜索
watch(
  () => [submitted.value, active.value, app.user?.id],
  async () => {
    search.ensureOwner(app.user?.id ?? '');
    keyword.value = submitted.value;
    if (submitted.value) await search.load(submitted.value, active.value);
    else {
      search.cancel();
      search.items = [];
      search.total = 0;
      search.error = '';
      search.ready = false;
      search.signature = '';
    }
    if (!disposed) {
      await nextTick();
      requestAnimationFrame(() => window.scrollTo({ top: search.scrollTop }));
    }
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  disposed = true;
  clearTimeout(delay);
  search.scrollTop = window.scrollY;
  search.cancel();
});
</script>

<template>
  <section class="global-search-page">
    <header class="search-heading">
      <span class="search-eyebrow">研途 · 搜索你的下一步</span>
      <h1>全局搜索</h1>
      <p class="muted">从题目、课程、文章到院校专业，找到你需要的学习资料。</p>
    </header>
    <form
      class="global-search-form card"
      role="search"
      aria-label="全局搜索条件"
      @submit.prevent="navigate()"
    >
      <AppIcon name="search" :size="22" />
      <input
        v-model="keyword"
        type="search"
        maxlength="100"
        aria-label="关键词"
        placeholder="输入关键词，如人工智能、北大、085404"
      />
      <button class="btn" type="submit" :disabled="!keyword.trim()">搜索</button>
    </form>
    <div class="search-tabs" role="tablist" aria-label="搜索分类">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        role="tab"
        type="button"
        :aria-selected="active === tab.key"
        :class="{ active: active === tab.key }"
        @click="navigate(tab.key)"
      >
        {{ tab.label }}
      </button>
    </div>
    <section
      class="card global-search-results"
      role="region"
      aria-label="搜索结果"
      aria-live="polite"
      :aria-busy="search.busy"
    >
      <div class="results-heading">
        <h2>{{ submitted ? `“${submitted}”的搜索结果` : '开始探索' }}</h2>
        <span v-if="search.ready" class="muted">共 {{ search.total }} 条结果</span>
      </div>
      <div v-if="!submitted" class="search-state">
        <AppIcon name="search" :size="32" />
        <h3>你想了解什么？</h3>
        <p>输入关键词，搜索五类真实业务资料。</p>
      </div>
      <div v-else-if="search.busy && !search.items.length" class="search-state" role="status">
        <h3>正在搜索…</h3>
        <p>正在查找与你相关的学习资料。</p>
      </div>
      <div v-else-if="search.ready && !search.items.length && !search.error" class="search-state">
        <h3>没有找到匹配结果</h3>
        <p>试试更短的关键词，或切换到「全部」分类。</p>
      </div>
      <article v-for="item in search.items" :key="item.id" class="global-search-result">
        <div class="result-meta">
          <span class="result-type" :data-type="item.bizType">{{ labels[item.bizType] }}</span
          ><span class="muted">研途学习资料</span>
        </div>
        <h3>
          <RouterLink :to="searchResultRoute(item, route.fullPath)"
            ><SearchHighlight :text="item.highlight.title?.[0] ?? item.title"
          /></RouterLink>
        </h3>
        <p>
          <SearchHighlight
            :text="item.highlight.summary?.[0] ?? item.highlight.content?.[0] ?? item.summary"
          />
        </p>
      </article>
      <div v-if="search.error" class="search-state search-error" role="alert">
        <h3>这次搜索未完成</h3>
        <p>{{ search.error }}</p>
        <button class="btn secondary" @click="search.load(submitted, active, false, true)">
          重新搜索</button
        ><RouterLink to="/schools">前往院校筛选</RouterLink>
      </div>
      <div v-if="search.hasMore && !search.error" class="search-more">
        <button
          class="btn secondary"
          :disabled="search.busy"
          @click="search.load(submitted, active, true)"
        >
          {{ search.busy ? '加载中…' : '加载更多' }}
        </button>
      </div>
      <p v-else-if="search.items.length && !search.busy && !search.error" class="search-end">
        已经展示全部结果
      </p>
    </section>
  </section>
</template>

<style scoped>
.global-search-page {
  display: grid;
  gap: 20px;
  max-width: 1000px;
  width: 100%;
  margin: 0 auto;
}
.search-heading {
  padding-top: 18px;
}
.search-eyebrow {
  color: var(--c-accent, #a57051);
  font-size: 12px;
  letter-spacing: 0.08em;
}
.search-heading h1 {
  margin: 10px 0;
  font-size: clamp(25px, 3vw, 34px);
}
.global-search-form {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  color: #a17960;
}
.global-search-form input {
  flex: 1;
  min-width: 0;
  border: 0;
  background: transparent;
  color: var(--c-text, #3c372f);
  font: inherit;
  outline-offset: 4px;
  padding: 10px 0;
}
.search-tabs {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.search-tabs button {
  border: 1px solid transparent;
  border-radius: 999px;
  padding: 9px 22px;
  color: #75675b;
  background: transparent;
  cursor: pointer;
  font: inherit;
  font-size: 14px;
}
.search-tabs button.active {
  background: #f3e4d7;
  border-color: #e8d3c1;
  color: #8a5537;
}
.global-search-results {
  padding: 24px 28px;
}
.results-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 18px;
  border-bottom: 1px solid #eee5dc;
}
.results-heading h2 {
  margin: 0;
  font-size: 16px;
  overflow-wrap: anywhere;
}
.result-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
}
.global-search-result {
  padding: 24px 0;
  border-bottom: 1px solid #f0e9e1;
}
.result-type {
  padding: 3px 9px;
  border-radius: 6px;
  background: #f1e8de;
  color: #946242;
}
.result-type[data-type='COURSE'] {
  background: #e9eee0;
  color: #62714a;
}
.result-type[data-type='QUESTION'] {
  background: #ece8f4;
  color: #7c6595;
}
.global-search-result h3 {
  margin: 12px 0 8px;
  font-size: 18px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.global-search-result h3 a {
  color: #664b37;
  text-decoration: none;
}
.global-search-result h3 a:hover {
  text-decoration: underline;
}
.global-search-result p {
  color: #8b7b6b;
  line-height: 1.9;
  margin: 0;
  overflow-wrap: anywhere;
}
.search-state {
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 10px;
  padding: 52px 16px;
  color: #998775;
}
.search-state h3,
.search-state p {
  margin: 0;
}
.search-more {
  display: flex;
  justify-content: center;
  padding-top: 24px;
}
.search-end {
  text-align: center;
  color: #aa9988;
  font-size: 12px;
  margin: 24px 0 0;
}
.search-error {
  color: #9d654d;
}
@media (max-width: 600px) {
  .global-search-page {
    gap: 16px;
  }
  .global-search-results {
    padding: 18px;
  }
  .search-tabs {
    gap: 4px;
  }
  .search-tabs button {
    padding: 8px 12px;
  }
  .global-search-form {
    gap: 8px;
    padding: 10px 12px;
  }
  .global-search-form input {
    font-size: 13px;
  }
}
</style>
