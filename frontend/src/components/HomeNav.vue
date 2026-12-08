<!-- 文件说明：顶栏主导航。简化成三个入口：我的学习（概览屏）/ 学习与提升（模块标签屏）/ 资讯与政策（独立页面）。 -->
<script setup lang="ts">
type NavItem = { id: string; label: string };
const props = defineProps<{ items: NavItem[]; activeId: string }>();
const emit = defineEmits<{ (event: 'select', id: string): void }>();
</script>

<template>
  <nav class="home-nav" aria-label="主导航">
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
  </nav>
</template>
