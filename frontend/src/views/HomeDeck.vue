<!-- 文件说明：首页分屏容器。首页固定两屏：第一屏「我的学习」概览，第二屏「学习与提升」模块标签；滚轮在屏末/屏首再滚一格整屏滑动。 -->
<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import type { DeckSection } from './home-views';
import ModuleHub from '../components/ModuleHub.vue';

const props = defineProps<{ sections: DeckSection[] }>();
const emit = defineEmits<{ (event: 'active', id: string): void }>();
const route = useRoute();
const root = ref<HTMLElement | null>(null);

/** 平滑滚动到某一屏；两屏都已在 DOM 中，不需要再等异步视图挂载。 */
function scrollTo(id: string, behavior: ScrollBehavior = 'smooth') {
  const el = root.value?.querySelector<HTMLElement>(`#sec-${id}`);
  if (!el) return;
  el.scrollIntoView({ behavior, block: 'start' });
}
defineExpose({ scrollTo, scrollToHash: () => scrollToHash() });

function scrollToHash() {
  const id = route.hash.replace('#', '');
  if (!id) return;
  scrollTo(id, 'auto');
}

let lockUntil = 0;
function deckNodes() {
  return Array.from(root.value?.querySelectorAll<HTMLElement>('[data-deck-id]') ?? []);
}
/** 当前所在区块：滚动到最靠上的那一屏。 */
function currentIndex(nodes: HTMLElement[]) {
  let index = 0;
  nodes.forEach((node, i) => {
    if (node.getBoundingClientRect().top <= 130) index = i;
  });
  return index;
}
/**
 * 滚轮翻屏：一屏内容读完（触底）或顶到边界时，再滚一格就整屏滑到相邻区块；
 * 区块内容比屏幕高时保持正常滚动，避免长列表被劫持。
 */
function onWheel(event: WheelEvent) {
  if (event.ctrlKey || Math.abs(event.deltaY) < 10) return;
  if (window.matchMedia('(max-width: 900px)').matches) return;
  if (Date.now() < lockUntil) return;
  const nodes = deckNodes();
  const index = currentIndex(nodes);
  const current = nodes[index];
  if (!current) return;
  const rect = current.getBoundingClientRect();
  const down = event.deltaY > 0;
  const atEnd = rect.bottom <= window.innerHeight + 12;
  const atStart = rect.top >= 120;
  if (down ? !atEnd : !atStart) return;
  const next = nodes[down ? index + 1 : index - 1];
  if (!next) return;
  event.preventDefault();
  lockUntil = Date.now() + 720;
  scrollTo(next.dataset.deckId || '', 'smooth');
  const id = next.dataset.deckId || '';
  history.replaceState(null, '', id === 'dashboard' ? location.pathname : `#${id}`);
  emit('active', id);
}

let spyObserver: IntersectionObserver | null = null;
onMounted(() => {
  // 只用来回报当前所在屏，让顶栏高亮跟着滚动走。
  spyObserver = new IntersectionObserver(
    (entries) => {
      const visible = entries
        .filter((entry) => entry.isIntersecting)
        .sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0];
      if (visible) emit('active', (visible.target as HTMLElement).dataset.deckId || '');
    },
    { rootMargin: '-45% 0px -45% 0px', threshold: [0, 0.2, 0.5] },
  );
  deckNodes().forEach((node) => spyObserver?.observe(node));
  window.addEventListener('wheel', onWheel, { passive: false });
  scrollToHash();
});
onBeforeUnmount(() => {
  spyObserver?.disconnect();
  window.removeEventListener('wheel', onWheel);
});
watch(
  () => route.hash,
  () => scrollToHash(),
);
</script>

<template>
  <div ref="root" class="deck">
    <section
      v-for="(section, index) in props.sections"
      :id="`sec-${section.id}`"
      :key="section.id"
      :data-deck-id="section.id"
      class="deck-sec"
      :class="`deck-sec--${section.id}`"
    >
      <div class="deck-inner">
        <header v-if="section.id !== 'dashboard'" class="deck-head">
          <span class="deck-index">{{ String(index + 1).padStart(2, '0') }}</span>
          <div class="deck-head__text">
            <span class="deck-eyebrow">{{ section.group }}</span>
            <h2 class="deck-title">{{ section.title }}</h2>
            <p class="deck-sub">{{ section.subtitle }}</p>
          </div>
        </header>
        <div class="deck-body">
          <component :is="section.comp" v-if="section.comp" />
          <ModuleHub v-else-if="section.hubGroups" :groups="section.hubGroups" />
        </div>
      </div>
    </section>
  </div>
</template>
