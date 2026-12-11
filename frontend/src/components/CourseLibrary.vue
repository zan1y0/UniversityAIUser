<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { useAppStore } from '../stores/app';
import { useStudyStore } from '../stores/study';
import { useSpeech } from '../composables/useSpeech';
import type { CourseUnit, Subject } from '../domain/types';
import AppIcon from './AppIcon.vue';
import LiveUnavailable from './LiveUnavailable.vue';
const props = defineProps<{
  units: CourseUnit[];
  subject: Subject;
  inlineAction?: boolean;
  metaDuration?: boolean;
}>();
const app = useAppStore();
const study = useStudyStore();
const selected = ref<string | null>(null);
const unit = computed(() => props.units.find((u) => u.id === selected.value));
const readerEl = ref<HTMLElement | null>(null);
const speech = useSpeech();
watch(
  () => props.units,
  () => {
    selected.value = null;
    speech.stop();
  },
);

function select(id: string) {
  selected.value = selected.value === id ? null : id;
  speech.stop();
}

async function openFirst() {
  const target =
    props.units.find((u) => !study.state.completedUnits.includes(u.id)) ?? props.units[0];
  if (!target) return;
  selected.value = target.id;
  speech.stop();
  await nextTick();
  readerEl.value?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

defineExpose({ openFirst });
function complete() {
  if (!unit.value) return;
  const id = unit.value.id;
  if (study.state.completedUnits.includes(id)) {
    study.uncompleteUnit(id);
    app.notify('已把这个单元改回未学习，对应的预计时长也从学习记录里撤掉了');
    return;
  }
  study.completeUnit(id, props.subject, unit.value.duration);
  app.notify('已记录本地课程完成状态，时长为课程预计时长');
}
</script>
<template>
  <LiveUnavailable v-if="app.mode === 'live'" capability="课程资料、进度与知识讲解" /><template
    v-else
  >
    <div class="course-list">
      <div
        v-for="(u, i) in units"
        :key="u.id"
        class="course-row"
        :class="{ active: selected === u.id, selectable: props.inlineAction === false }"
        :role="props.inlineAction === false ? 'button' : undefined"
        :tabindex="props.inlineAction === false ? 0 : undefined"
        @click="props.inlineAction === false ? select(u.id) : undefined"
        @keydown.enter="props.inlineAction === false ? select(u.id) : undefined"
      >
        <span class="course-idx">{{ String(i + 1).padStart(2, '0') }}</span>
        <div class="course-body">
          <div class="course-title">
            <h3>{{ u.title }}</h3>
            <span class="tag" :class="study.state.completedUnits.includes(u.id) ? 'green' : ''">{{
              study.state.completedUnits.includes(u.id) ? '已学完' : u.tag
            }}</span>
          </div>
          <p class="course-meta">
            {{ u.points[0]
            }}<template v-if="props.metaDuration !== false"> · 预计 {{ u.duration }} 分钟</template>
          </p>
        </div>
        <span class="course-time">{{ u.duration }} 分钟</span>
        <button
          v-if="props.inlineAction !== false"
          class="btn secondary course-btn"
          @click.stop="select(u.id)"
        >
          {{ selected === u.id ? '正在阅读' : study.state.completedUnits.includes(u.id) ? '复习' : '开始学习' }}
          <AppIcon name="arrow" :size="14" />
        </button>
      </div>
    </div>

    <section v-if="unit" ref="readerEl" class="card course-reader" style="scroll-margin-top: 76px">
      <div class="card-heading">
        <h2>{{ unit.title }}</h2>
        <button
          class="text-btn"
          @click="
            selected = null;
            speech.stop();
          "
        >
          收起
        </button>
      </div>
      <p class="reading">{{ unit.content }}</p>
      <ul class="point-list">
        <li v-for="point in unit.points" :key="point">{{ point }}</li>
      </ul>
      <div class="form-actions">
        <button class="btn" @click="complete">
          <AppIcon :name="study.state.completedUnits.includes(unit.id) ? 'arrow' : 'check'" :size="15" />{{
            study.state.completedUnits.includes(unit.id) ? '取消学完' : '标记已学完'
          }}</button
        >
        <button
          class="btn secondary"
          @click="speech.speaking.value ? speech.stop() : speech.speak(unit.content)"
        >
          <AppIcon name="volume" :size="15" />{{
            speech.speaking.value ? '停止朗读' : '带读讲解'
          }}</button
        >
        <RouterLink
          class="btn secondary"
          :to="{ path: '/qa', query: { question: `请引导我理解${unit.title}` } }"
          >继续提问</RouterLink
        >
      </div>
      <p v-if="speech.error.value" class="inline-error">{{ speech.error.value }}</p>
      <p class="muted small space-top">
        学习资料为前端演示内容，完成后只记录本地示例进度。实际考纲、真题与参考书应以授权资料为准。
      </p>
    </section>
  </template>
</template>