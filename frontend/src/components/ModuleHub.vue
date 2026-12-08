<!-- 文件说明：首页第二屏「学习与提升」的模块选择区。按「学习 / 提升」分组显示标签，点标签直接跳到对应模块的独立页面，不把模块内容嵌进首页。 -->
<script setup lang="ts">
import { computed, ref } from 'vue';
import AppIcon from './AppIcon.vue';
import type { HubGroup } from '../views/home-views';

const props = defineProps<{ groups: HubGroup[] }>();
const active = ref(props.groups[0]?.label ?? '');
const activeGroup = computed(
  () => props.groups.find((group) => group.label === active.value) ?? props.groups[0],
);
</script>

<template>
  <div class="hub">
    <div class="hub-tabs" role="tablist" aria-label="学习与提升模块分组">
      <button
        v-for="group in props.groups"
        :key="group.label"
        type="button"
        role="tab"
        class="hub-tab"
        :class="{ active: active === group.label }"
        :aria-selected="active === group.label"
        @click="active = group.label"
      >
        {{ group.label }}
        <span class="hub-tab__count">{{ group.items.length }}</span>
      </button>
    </div>
    <transition name="hub-fade" mode="out-in">
      <div
        :key="activeGroup?.label"
        class="hub-grid"
        role="tabpanel"
        :aria-label="`${activeGroup?.label ?? ''}模块`"
      >
        <RouterLink
          v-for="item in activeGroup?.items ?? []"
          :key="item.path"
          :to="item.path"
          class="hub-card"
        >
          <span class="hub-card__icon"><AppIcon :name="item.icon" :size="22" /></span>
          <span class="hub-card__text">
            <b>{{ item.short }}</b>
            <small>{{ item.title }}</small>
            <em>{{ item.subtitle }}</em>
          </span>
          <AppIcon class="hub-card__go" name="chevron" :size="16" />
        </RouterLink>
      </div>
    </transition>
    <p class="hub-hint">
      点击标签会直接进入对应模块的独立页面；页面上滑或点顶栏「我的学习」可回到概览。
    </p>
  </div>
</template>
