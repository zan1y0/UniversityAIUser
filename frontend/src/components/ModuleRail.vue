<!-- 文件说明：模块页顶部的「学习与提升」分支导航。进入任一模块后仍可横向切换其它模块，并保留回到模块选择区的出口。 -->
<script setup lang="ts">
import { computed } from 'vue';
import AppIcon from './AppIcon.vue';
import type { HubGroup } from '../views/home-views';

const props = defineProps<{ groups: HubGroup[]; current: string }>();
defineEmits<{ back: [] }>();

// 只展示当前模块所属的分支：从「学习」进入只出现学习的四个模块，从「提升」进入只出现提升的五个模块。
const railGroups = computed(() => {
  const active = props.groups.find((group) => group.items.some((item) => item.path === props.current));
  return active ? [active] : props.groups;
});
</script>

<template>
  <nav class="module-rail" aria-label="学习与提升模块切换">
    <div class="module-rail__inner">
      <div class="module-rail__groups">
        <div
          v-for="(group, index) in railGroups"
          :key="group.label"
          class="module-rail__group"
          :class="{ 'module-rail__group--divided': index > 0 }"
          role="group"
          :aria-label="group.label"
        >
          <RouterLink
            v-for="item in group.items"
            :key="item.path"
            :to="item.path"
            class="module-rail__item"
            :class="{ active: current === item.path }"
            :aria-current="current === item.path ? 'page' : undefined"
          >
            <AppIcon :name="item.icon" :size="15" />
            <span>{{ item.short }}</span>
          </RouterLink>
        </div>
      </div>
      <button type="button" class="module-rail__all" @click="$emit('back')">
        <AppIcon name="layers" :size="14" />全部模块
      </button>
    </div>
  </nav>
</template>

<style scoped>
.module-rail {
  margin-inline: calc(50% - 50vw);
  background: #fffaf6;
  border-bottom: 1px solid #f0e3d9;
}
.module-rail__inner {
  display: flex;
  align-items: center;
  gap: 14px;
  max-width: 1320px;
  margin: 0 auto;
  padding: 0 40px;
  height: 52px;
}
.module-rail__groups {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  overflow-x: auto;
  scrollbar-width: none;
}
.module-rail__groups::-webkit-scrollbar {
  display: none;
}
.module-rail__group {
  display: flex;
  align-items: center;
  gap: 2px;
}
.module-rail__group--divided {
  margin-left: 6px;
  padding-left: 10px;
  border-left: 1px solid var(--c-line);
}
.module-rail__item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: none;
  padding: 6px 11px;
  border: 1px solid transparent;
  border-radius: 999px;
  font-size: 12.5px;
  line-height: 1;
  color: #6a6157;
  white-space: nowrap;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.module-rail__item:hover {
  background: var(--c-surface-soft);
  color: var(--c-text);
}
.module-rail__item.active {
  background: #fbe8da;
  border-color: #f0d3bf;
  color: #9f4a1d;
  font-weight: 600;
}
.module-rail__all {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: none;
  margin-left: auto;
  padding: 6px 11px;
  border: 1px solid var(--c-line);
  border-radius: 999px;
  background: #fff;
  font-size: 12px;
  color: #6d655b;
  cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease;
}
.module-rail__all:hover {
  border-color: #e6c9b7;
  color: var(--c-accent-text, #ab5b2c);
}
@media (max-width: 720px) {
  .module-rail__inner {
    padding: 0 16px;
    height: 46px;
    gap: 8px;
  }
  .module-rail__all {
    order: -1;
    margin-left: 0;
    margin-right: 2px;
  }
}
</style>