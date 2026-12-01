<!-- 文件说明：专业课程页面组件，组织页面展示及相关交互。 -->
<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, ref } from 'vue';
import { professionalCourses } from '../data/demo';
import CourseLibrary from '../components/CourseLibrary.vue';
import AppIcon from '../components/AppIcon.vue';
import LiveUnavailable from '../components/LiveUnavailable.vue';
import { useAppStore } from '../stores/app';
const app = useAppStore();
const discipline = ref('计算机');
const course = computed(() => professionalCourses[discipline.value]!);
</script>
<template>
  <LiveUnavailable v-if="app.mode === 'live'" capability="专业知识体系与参考书资料" />

  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '知识体系' },
      { id: 'secondary', label: '参考书与备考建议' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>知识体系</h2>
            <div class="seg" role="group" aria-label="专业学科">
              <button
                v-for="d in Object.keys(professionalCourses)"
                :key="d"
                class="seg-item"
                :class="{ active: discipline === d }"
                @click="discipline = d"
              >
                {{ d }}
              </button>
            </div>
          </div>
          <div class="dash-list">
            <div v-for="(unit, i) in course.units" :key="unit.id" class="dash-row prof-row">
              <span class="course-idx">{{ String(i + 1).padStart(2, '0') }}</span>
              <div class="dash-row-main">
                <div class="dash-row-title">{{ unit.title }}</div>
                <p class="dash-row-meta">{{ unit.points.join(' / ') }}</p>
              </div>
              <div class="dash-row-col">
                <span>时长</span>
                <b>{{ unit.duration }} 分</b>
              </div>
            </div>
          </div>
        </section>

        <section class="card">
          <div class="card-heading">
            <h2>单元精讲</h2>
            <span class="muted small">点开单元可阅读讲解并标记学完</span>
          </div>
          <CourseLibrary :units="course.units" subject="专业课" />
        </section></div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card">
          <div class="card-heading">
            <h2>参考书与考点</h2>
            <AppIcon name="layers" :size="15" />
          </div>
          <ul class="rail-notes rail-books">
            <li v-for="book in course.books" :key="book">{{ book }}</li>
          </ul>
          <p class="muted small">
            此处列出学习方向，不代表目标院校指定书目。选择学校后，应核实正式专业目录、参考书版本及考试范围。
          </p>
          <RouterLink to="/schools" class="btn secondary stretch"
            >先确认目标院校<AppIcon name="arrow" :size="14"
          /></RouterLink>
        </section>

        <section class="card">
          <div class="card-heading"><h2>备考提醒</h2></div>
          <ul class="rail-notes">
            <li>结合知识体系复习，并通过单元练习检验理解。</li>
            <li>专业课差异大，务必以目标院校当年大纲为准。</li>
          </ul>
          <RouterLink to="/practice" class="btn stretch"
            ><AppIcon name="pen" :size="15" />针对本章刷题</RouterLink
          >
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>
