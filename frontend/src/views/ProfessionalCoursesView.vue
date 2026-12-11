<script setup lang="ts">
import { computed, ref } from 'vue';
import CourseLibrary from '../components/CourseLibrary.vue';
import AppIcon from '../components/AppIcon.vue';
import { professionalCourses } from '../data/demo';
import { majorLabel } from '../domain/majors';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const library = ref<InstanceType<typeof CourseLibrary> | null>(null);
const current = computed(() => app.major ?? { discipline: '计算机', label: '计算机' });
const course = computed(
  () => professionalCourses[current.value.discipline] ?? professionalCourses['计算机']!,
);
const minutes = computed(() => course.value.units.reduce((sum, unit) => sum + unit.duration, 0));
</script>

<template>
  <section class="card scope-bar">
    <span class="scope-mark">{{ current.label[0] }}</span>
    <div class="scope-main">
      <div class="scope-title">我的专业 · {{ current.label }}</div>
      <p class="muted">
        {{ majorLabel(current.discipline) }}学科 · {{ course.units.length }} 个知识单元 ·
        {{ minutes }} 分钟
      </p>
    </div>
  </section>

  <section class="card">
    <div class="card-heading">
      <h2>知识体系与单元精讲</h2>
      <div class="head-actions">
        <RouterLink to="/profile" class="btn secondary">切换科目</RouterLink>
        <button class="btn" @click="library?.openFirst()"
          >开始学习<AppIcon name="arrow" :size="14"
        /></button>
      </div>
    </div>
    <CourseLibrary
      ref="library"
      :units="course.units"
      subject="专业课"
      :inline-action="false"
      :meta-duration="false"
    />
  </section>

  <div class="panel-grid">
    <section class="card">
      <div class="card-heading">
        <h2>参考书方向</h2>
        <AppIcon name="layers" :size="15" />
      </div>
      <ul class="rail-notes rail-books">
        <li v-for="book in course.books" :key="book">{{ book }}</li>
      </ul>
      <p class="muted small">
        此处只列出学习方向，不代表目标院校指定书目。正式书目、版本与考试范围要以目标院校当年专业目录为准。
      </p>
    </section>

    <section class="card">
      <div class="card-heading"><h2>备考提醒</h2></div>
      <ul class="rail-notes">
        <li>先按知识体系过一遍，再用单元练习检验是否真的理解。</li>
        <li>专业课各校差异大，务必以目标院校当年大纲与参考书版本为准。</li>
        <li>换专业后这套内容会整体切换，不要混着背。</li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.scope-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.scope-mark {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 13px;
  font-weight: 600;
}
.scope-main {
  flex: 1;
  min-width: 160px;
}
.scope-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--c-text);
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.head-actions :deep(.btn) {
  padding: 6px 11px;
  font-size: 11.5px;
}
:deep(.course-row.selectable) {
  grid-template-columns: 26px minmax(0, 1fr) 74px;
  cursor: pointer;
}
:deep(.course-row.selectable:hover) {
  background: #f8fafc;
}
:deep(.course-row.selectable.active:hover) {
  background: var(--c-accent-soft-2);
}
</style>