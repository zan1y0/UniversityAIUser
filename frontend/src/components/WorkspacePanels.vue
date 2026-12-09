<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue';

const props = defineProps<{
  tabs: { id: string; label: string }[];
  label?: string;
}>();
const selected = defineModel<string>({ default: '' });
const id = useId();
const active = computed(() =>
  props.tabs.some((tab) => tab.id === selected.value) ? selected.value : props.tabs[0]?.id,
);
// 首次进入时才挂载，切换后保留表单、答题和图表状态。
const visited = ref(new Set<string>());
watch(
  active,
  (value) => {
    if (value) visited.value.add(value);
  },
  { immediate: true },
);
function navigate(event: KeyboardEvent, index: number) {
  let next = index;
  if (event.key === 'ArrowRight') next = (index + 1) % props.tabs.length;
  else if (event.key === 'ArrowLeft') next = (index - 1 + props.tabs.length) % props.tabs.length;
  else if (event.key === 'Home') next = 0;
  else if (event.key === 'End') next = props.tabs.length - 1;
  else return;
  event.preventDefault();
  selected.value = props.tabs[next]!.id;
  const list = (event.currentTarget as HTMLElement).parentElement;
  list?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next]?.focus();
}
</script>

<template>
  <div class="workspace-panels">
    <div class="workspace-tabs" role="tablist" :aria-label="label || '页面分区'">
      <button
        v-for="(tab, index) in tabs"
        :id="`${id}-tab-${tab.id}`"
        :key="tab.id"
        type="button"
        role="tab"
        :aria-controls="`${id}-panel-${tab.id}`"
        :aria-selected="active === tab.id"
        :tabindex="active === tab.id ? 0 : -1"
        :class="{ active: active === tab.id }"
        @click="selected = tab.id"
        @keydown="navigate($event, index)"
      >
        {{ tab.label }}
      </button>
    </div>
    <section
      v-for="tab in tabs"
      :id="`${id}-panel-${tab.id}`"
      :key="tab.id"
      v-show="active === tab.id"
      role="tabpanel"
      :aria-labelledby="`${id}-tab-${tab.id}`"
      :tabindex="0"
      class="workspace-panel"
    >
      <slot v-if="visited.has(tab.id)" :name="tab.id" />
    </section>
  </div>
</template>
