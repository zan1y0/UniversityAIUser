<script setup lang="ts">
import { computed } from 'vue';
const props = defineProps<{ text: string }>();
const parts = computed(() =>
  props.text
    .split(/(<mark>[\s\S]*?<\/mark>)/g)
    .filter(Boolean)
    .map((text) => ({
      marked: text.startsWith('<mark>') && text.endsWith('</mark>'),
      text: text.startsWith('<mark>') && text.endsWith('</mark>') ? text.slice(6, -7) : text,
    })),
);
</script>
<template>
  <span
    ><template v-for="(part, index) in parts" :key="index"
      ><mark v-if="part.marked">{{ part.text }}</mark
      ><template v-else>{{ part.text }}</template></template
    ></span
  >
</template>
<style scoped>
mark {
  background: #fae5cc;
  color: #8a4e28;
  border-radius: 3px;
  padding: 0 2px;
}
</style>
