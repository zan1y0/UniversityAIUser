<!-- 文件说明：公共课程页面组件，组织页面展示及相关交互。 -->
<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, ref } from 'vue';
import { publicCourses } from '../data/demo';
import type { Subject } from '../domain/types';
import CourseLibrary from '../components/CourseLibrary.vue';
import AppIcon from '../components/AppIcon.vue';
import { useStudyStore } from '../stores/study';
const subject = ref<Subject>('数学');
const study = useStudyStore();
const units = computed(() => publicCourses[subject.value] || []);
const completed = computed(
  () => units.value.filter((u) => study.state.completedUnits.includes(u.id)).length,
);

const progress = computed(() =>
  units.value.length ? Math.round((completed.value / units.value.length) * 100) : 0,
);
const next = computed(() => units.value.find((u) => !study.state.completedUnits.includes(u.id)));
</script>
<template>
  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '课程学习' },
      { id: 'secondary', label: '进度与学习建议' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>课程单元</h2>
            <div class="seg" role="group" aria-label="公共课科目">
              <button
                v-for="s in ['数学', '英语', '政治']"
                :key="s"
                class="seg-item"
                :class="{ active: subject === s }"
                @click="subject = s as Subject"
              >
                {{ s }}
              </button>
            </div>
          </div>
          <CourseLibrary :units="units" :subject="subject" />
        </section></div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card">
          <div class="card-heading">
            <h2>学习进度</h2>
            <span class="muted small">{{ progress }}%</span>
          </div>
          <div class="rail-progress">
            <div class="rail-bar"><i :style="{ width: `${progress}%` }" /></div>
            <p>已完成 {{ completed }} 个，还剩 {{ units.length - completed }} 个单元。</p>
          </div>
          <RouterLink
            v-if="next"
            class="btn stretch"
            :to="{ path: '/qa', query: { question: `请引导我理解${next.title}` } }"
            ><AppIcon name="chat" :size="15" />问懂下一个单元</RouterLink
          >
          <RouterLink v-else to="/practice" class="btn stretch"
            ><AppIcon name="pen" :size="15" />去做一组题</RouterLink
          >
        </section>

        <section class="card">
          <div class="card-heading"><h2>学习提示</h2></div>
          <ul class="rail-notes">
            <li>先看导图式要点，再回到教材原文核对。</li>
            <li>每个单元结束后用 3 道题检验理解。</li>
            <li>跟读与提问都可以随时暂停，进度只记在本机。</li>
          </ul>
          <RouterLink to="/planning" class="btn secondary stretch">调整我的学习计划</RouterLink>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>
