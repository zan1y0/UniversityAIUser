<!-- 顶栏主导航：我的学习、学习与提升、资讯与政策，以及院校专业全文搜索。 -->
<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import AppIcon from './AppIcon.vue';

const route = useRoute();
const router = useRouter();
const keyword = ref('');
watch(
  () => route.query.q,
  (q) => {
    keyword.value = typeof q === 'string' ? q : '';
  },
  { immediate: true },
);
function search() {
  const q = keyword.value.trim();
  if (q) void router.push({ path: '/search', query: { q } });
}
type NavItem = { id: string; label: string };
const props = defineProps<{ items: NavItem[]; activeId: string }>();
const emit = defineEmits<{ (event: 'select', id: string): void }>();
</script>

<template>
  <nav class="home-nav" aria-label="主导航">
    <div class="home-nav__inner">
      <div class="home-nav__list">
        <button
          v-for="item in props.items"
          :key="item.id"
          type="button"
          class="home-nav__link"
          :class="{ active: props.activeId === item.id }"
          :aria-current="props.activeId === item.id ? 'page' : undefined"
          @click="emit('select', item.id)"
        >
          {{ item.label }}
        </button>
      </div>
      <form class="nav-search" role="search" aria-label="全局搜索" @submit.prevent="search">
        <AppIcon name="search" :size="17" />
        <input
          v-model="keyword"
          type="search"
          maxlength="100"
          required
          aria-label="搜索题目、课程、文章、学校、专业"
          placeholder="搜索题目、课程、文章、学校、专业"
        />
        <button type="submit" :disabled="!keyword.trim()">搜索</button>
      </form>
    </div>
  </nav>
</template>

<style scoped>
.home-nav__inner {
  display: grid;
  grid-template-columns: minmax(0, 400px) minmax(0, 400px);
  align-items: center;
  gap: 64px;
  max-width: 1320px;
  margin: 0 auto;
  padding: 0 40px;
}
.home-nav__list {
  margin: 0;
  padding: 0;
}
.nav-search {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  margin: 8px 0;
  padding: 5px 6px 5px 12px;
  border: 1px solid var(--c-border, #ded8d0);
  border-radius: 12px;
  color: var(--c-muted, #746b60);
  background: var(--c-surface, #fff);
}
.nav-search:focus-within {
  outline: 2px solid var(--c-accent, #a57051);
  outline-offset: 2px;
}
.nav-search input {
  flex: 1;
  min-width: 0;
  width: 100%;
  border: 0;
  outline: 0;
  padding: 5px 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 13px;
}
.nav-search button {
  flex-shrink: 0;
  border: 0;
  border-radius: 8px;
  padding: 7px 12px;
  background: var(--c-accent, #a57051);
  color: white;
  cursor: pointer;
}
.nav-search button:disabled {
  opacity: 0.5;
  cursor: default;
}
@media (max-width: 1200px) {
  .home-nav__inner {
    padding-inline: 26px;
    gap: 32px;
  }
}
@media (max-width: 900px) {
  .home-nav__inner {
    padding-inline: 20px;
    gap: 20px;
  }
}
@media (max-width: 720px) {
  .home-nav__inner {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
}
@media (max-width: 650px) {
  .home-nav__inner {
    padding-inline: 14px;
  }
}
</style>
