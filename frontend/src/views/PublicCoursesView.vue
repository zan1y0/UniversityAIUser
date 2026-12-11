<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { publicCourses } from '../data/demo';
import type { CourseUnit, Subject } from '../domain/types';
import { useAppStore } from '../stores/app';
import { useStudyStore } from '../stores/study';
import { useSpeech } from '../composables/useSpeech';
import AppIcon from '../components/AppIcon.vue';

const subjects: Subject[] = ['数学', '英语', '政治'];
const subject = ref<Subject>('数学');
const study = useStudyStore();
const app = useAppStore();
const speech = useSpeech();
const selectedId = ref('');
const readerEl = ref<HTMLElement | null>(null);

const units = computed(() => publicCourses[subject.value] || []);
const unit = computed(() => units.value.find((u) => u.id === selectedId.value) ?? null);
const pointTotal = computed(() => units.value.reduce((sum, u) => sum + u.points.length, 0));

function done(u: CourseUnit): boolean {
  return study.state.completedUnits.includes(u.id);
}

async function start(u: CourseUnit) {
  selectedId.value = u.id;
  speech.stop();
  await nextTick();
  readerEl.value?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function complete() {
  if (!unit.value) return;
  const id = unit.value.id;
  if (study.state.completedUnits.includes(id)) {
    study.uncompleteUnit(id);
    app.notify('已把这个单元改回未学习，对应的预计时长也从学习记录里撤掉了');
    return;
  }
  study.completeUnit(id, subject.value, unit.value.duration);
  app.notify('已记录本地课程完成状态，时长为课程预计时长');
}

function speak() {
  if (!unit.value) return;
  if (speech.speaking.value) speech.stop();
  else speech.speak(unit.value.content);
}

watch(subject, () => {
  selectedId.value = '';
  speech.stop();
});

const pad = (i: number) => String(i + 1).padStart(2, '0');
</script>

<template>
  <div class="pc-page">
    <section class="card units-card">
      <div class="card-heading">
        <h2>课程单元</h2>
        <span class="card-hint">共 {{ units.length }} 个单元 · {{ pointTotal }} 条要点</span>
        <select v-model="subject" class="subject-select" aria-label="公共课科目">
          <option v-for="s in subjects" :key="s" :value="s">{{ s }}</option>
        </select>
      </div>

      <div class="units">
        <div
          v-for="(u, i) in units"
          :key="u.id"
          class="unit"
          :class="{ active: selectedId === u.id }"
        >
          <span class="unit-idx">{{ pad(i) }}</span>
          <div class="unit-body">
            <p class="unit-title">
              {{ u.title }}
              <span class="tag" :class="done(u) ? 'green' : ''">{{ done(u) ? '已学完' : u.tag }}</span>
            </p>
            <p class="unit-meta">预计 {{ u.duration }} 分钟 · {{ u.points.length }} 条要点</p>
          </div>
          <button class="btn secondary unit-btn" @click="start(u)">
            {{ selectedId === u.id ? '正在查看' : done(u) ? '复习' : '开始学习' }}
            <AppIcon name="arrow" :size="14" />
          </button>
        </div>
      </div>

      <p class="units-note">
        <template v-if="units.length > 4">单元在卡片内滚动查看其余条目 · </template>学习进度只记录在本浏览器
      </p>
    </section>

    <section v-if="unit" ref="readerEl" class="card reader-card">
      <div class="card-heading">
        <h2>{{ unit.title }}</h2>
      </div>
      <p class="reader-meta">
        <span class="tag">{{ unit.tag }}</span>
        <span>{{ subject }}</span>
        <span>预计 {{ unit.duration }} 分钟</span>
        <span>{{ unit.points.length }} 条要点</span>
      </p>

      <div class="reader-grid">
        <div class="reader-main">
          <p class="block-title">本单元讲解</p>
          <p class="reading">{{ unit.content }}</p>
          <p class="explain-meta">课程资料为前端演示内容，实际考纲与参考书应以授权资料为准。</p>
        </div>

        <aside class="reader-side">
          <p class="block-title">本单元考点</p>
          <ul class="point-list">
            <li v-for="point in unit.points" :key="point">{{ point }}</li>
          </ul>
          <div class="reader-actions">
            <button class="btn secondary" @click="complete">
              <AppIcon :name="done(unit) ? 'arrow' : 'check'" :size="15" />{{
                done(unit) ? '取消学完' : '标记已学完'
              }}
            </button>
            <button class="btn secondary" @click="speak">
              <AppIcon name="volume" :size="15" />{{
                speech.speaking.value ? '停止朗读' : '带读讲解'
              }}
            </button>
          </div>
          <p v-if="speech.error.value" class="inline-error">{{ speech.error.value }}</p>
          <p class="side-note">完成状态只记录在本浏览器的学习进度中，不代表真实学习时长。</p>
        </aside>
      </div>
    </section>
  </div>
</template>

<style scoped>
.pc-page {
  display: grid;
  gap: 18px;
}
.card-hint {
  margin-right: auto;
  font-size: 11px;
  color: #7d8e9d;
}
.subject-select {
  height: 28px;
  padding: 0 26px 0 10px;
  border: 1px solid #e8eef3;
  border-radius: 7px;
  background: #fff;
  font-size: 12px;
  color: #243447;
  cursor: pointer;
}
.units {
  margin-top: 8px;
  max-height: calc(62px * 4);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-right: 4px;
  scroll-snap-type: y mandatory;
  scrollbar-width: thin;
  scrollbar-color: transparent transparent;
}
.units:hover {
  scrollbar-color: rgba(148, 166, 180, 0.55) transparent;
}
.units::-webkit-scrollbar {
  width: 8px;
}
.units::-webkit-scrollbar-track {
  background: transparent;
}
.units::-webkit-scrollbar-thumb {
  background: transparent;
  border-radius: 8px;
}
.units:hover::-webkit-scrollbar-thumb {
  background: rgba(148, 166, 180, 0.55);
}
.unit {
  display: flex;
  align-items: center;
  gap: 14px;
  height: 62px;
  padding: 0 10px;
  border-radius: 8px;
  scroll-snap-align: start;
}
.unit + .unit {
  box-shadow: inset 0 1px 0 #f1f4f7;
}
.unit:hover {
  background: #fbfcfd;
}
.unit.active {
  background: #eef6f7;
}
.unit-idx {
  width: 22px;
  font-size: 11px;
  color: #9aa9b5;
  font-variant-numeric: tabular-nums;
}
.unit-body {
  min-width: 0;
  flex: 1;
}
.unit-title {
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: #243447;
}
.unit-meta {
  margin: 2px 0 0;
  font-size: 11.5px;
  color: #7d8e9d;
}
.unit-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 12px;
  font-size: 12px;
}
.units-note {
  margin: 10px 0 0;
  padding-top: 10px;
  border-top: 1px dashed #e8eef3;
  font-size: 11px;
  color: #7d8e9d;
}
.reader-meta {
  margin: 0 0 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  font-size: 11.5px;
  color: #7d8e9d;
}
.reader-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 30px;
}
.block-title {
  margin: 0 0 8px;
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #6f8291;
}
.reading {
  margin: 0;
  padding: 14px 16px;
  border-radius: 8px;
  background: #f7fafc;
  font-size: 12.5px;
  line-height: 1.9;
  color: #35495c;
}
.explain-meta {
  margin: 10px 0 0;
  font-size: 10.5px;
  color: #9aa9b5;
}
.point-list {
  margin: 0;
  padding-left: 16px;
  font-size: 12px;
  line-height: 1.85;
  color: #3d5164;
}
.reader-actions {
  margin-top: 14px;
  display: flex;
  gap: 8px;
}
.reader-actions .btn {
  flex: 1;
  justify-content: center;
  padding: 6px 10px;
  font-size: 12px;
}
.side-note {
  margin: 10px 0 0;
  font-size: 10.5px;
  line-height: 1.7;
  color: #9aa9b5;
}
.inline-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
@media (max-width: 1100px) {
  .reader-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>