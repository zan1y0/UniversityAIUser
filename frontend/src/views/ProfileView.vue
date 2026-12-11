<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program } from '../api/generated';
import { majors, majorLabel } from '../domain/majors';
import { professionalCourses } from '../data/demo';
import type { MajorChoice } from '../domain/types';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const live = computed(() => app.mode === 'live');
const query = ref('');
const discipline = ref(app.major?.discipline ?? '计算机');
const year = ref(app.major?.year ?? 2026);
const programs = ref<Program[]>([]);
const busy = ref(false);
const errorText = ref('');

const current = computed<MajorChoice | null>(() => app.major);
const currentUnits = computed(() =>
  current.value && !current.value.programId ? professionalCourses[current.value.discipline]?.units : undefined,
);

interface MajorRow {
  id: string;
  title: string;
  tag: string;
  meta: string;
  active: boolean;
  choice: MajorChoice;
}

function demoRow(key: string): MajorRow {
  const course = professionalCourses[key]!;
  const minutes = course.units.reduce((sum, unit) => sum + unit.duration, 0);
  return {
    id: key,
    title: majorLabel(key),
    tag: '学科',
    meta: `${course.units.length} 个知识单元 · ${minutes} 分钟 · ${course.books.length} 本参考书`,
    active: current.value?.discipline === key && !current.value?.programId,
    choice: { discipline: key, label: majorLabel(key) },
  };
}

const demoRows = computed(() => {
  const keyword = query.value.trim();
  return Object.keys(professionalCourses)
    .filter((key) => !keyword || majorLabel(key).includes(keyword))
    .map(demoRow);
});

const liveRows = computed<MajorRow[]>(() =>
  programs.value.map((program) => ({
    id: program.id,
    title: program.programName,
    tag: program.schoolName,
    meta: [
      program.major,
      program.region,
      `${program.year} 年`,
      program.scoreLine === null ? '参考线待公布' : `参考线 ${program.scoreLine}`,
    ].join(' · '),
    active: app.major?.programId === program.id,
    choice: {
      discipline: discipline.value,
      label: program.programName,
      programId: program.id,
      schoolName: program.schoolName,
      programName: program.programName,
      year: Number(year.value),
    },
  })),
);

const rows = computed(() => (live.value ? liveRows.value : demoRows.value));

async function search() {
  if (!live.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    const keyword = query.value.trim();
    const page = await execute('op019', {
      query: {
        year: Number(year.value),
        page: 1,
        pageSize: 20,
        ...(keyword ? { major: keyword } : {}),
      },
    });
    programs.value = page.items;
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '查询院校专业失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

function select(choice: MajorChoice) {
  app.setMajor(choice);
  app.notify(`已把报考专业设为「${choice.label}」，专业课学习只显示这一套内容`);
}

let timer: ReturnType<typeof setTimeout> | undefined;
watch([query, year], () => {
  if (!live.value) return;
  clearTimeout(timer);
  timer = setTimeout(search, 350);
});

watch(discipline, (value) => {
  if (app.major) app.setMajor({ ...app.major, discipline: value });
});

onMounted(() => {
  if (live.value) {
    void search();
    return;
  }
  if (!app.major) app.setMajor({ discipline: '计算机', label: '计算机' });
});
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>个人主页</h1>
      <p class="muted">在这里设置报考专业，学习内容会跟着只显示这一个专业。</p>
    </div>
    <span class="date-label">{{
      new Date().toLocaleDateString('zh-CN', { month: 'long', day: 'numeric', weekday: 'long' })
    }}</span>
  </div>

  <section class="card current-card">
    <span class="major-mark">{{ (current?.label ?? '未')[0] }}</span>
    <div class="current-main">
      <div class="current-title">{{ current?.label ?? '还没有选择报考专业' }}</div>
      <p class="muted">
        <template v-if="!current">在下面搜索并选择一个专业，专业课学习才会显示对应内容。</template>
        <template v-else-if="current.programId"
          >{{ current.schoolName }} · {{ majorLabel(current.discipline) }} · {{ current.year }} 年</template
        >
        <template v-else
          >{{ majorLabel(current.discipline) }}学科 ·
          {{ live ? '真实接口模式需要选定院校专业后才有内容' : '演示数据里的专业课内容' }}</template
        >
      </p>
    </div>
    <div v-if="current && currentUnits" class="current-stats">
      <div>
        <b>{{ currentUnits.length }}</b><span>知识单元</span>
      </div>
      <div>
        <b>{{ currentUnits.reduce((sum, unit) => sum + unit.duration, 0) }}</b><span>预计分钟</span>
      </div>
      <div>
        <b>{{ professionalCourses[current.discipline]?.books.length ?? 0 }}</b><span>参考书</span>
      </div>
    </div>
  </section>

  <section class="card">
    <div class="card-heading">
      <h2>报考专业</h2>
      <span class="muted small">{{
        live ? '按专业名查询院校专业目录，选中后立即生效' : '演示数据里只有这 4 个学科'
      }}</span>
    </div>

    <div v-if="live" class="live-fields">
      <label class="field">
        <span>学科门类</span>
        <select v-model="discipline">
          <option v-for="major in majors" :key="major.api" :value="major.key">
            {{ major.label }}
          </option>
        </select>
      </label>
      <label class="field">
        <span>考试年份</span>
        <input v-model.number="year" type="number" min="2000" max="2100" />
      </label>
    </div>

    <div class="search-row">
      <input
        v-model="query"
        type="search"
        :placeholder="live ? '搜索院校专业名称，如 计算机' : '搜索学科，如 计算机'"
        aria-label="搜索报考专业"
      />
      <button v-if="live" class="btn" :disabled="busy" @click="search">
        {{ busy ? '查询中…' : '查找' }}
      </button>
    </div>
    <p v-if="errorText" class="search-error">{{ errorText }}</p>

    <div class="major-list">
      <div v-for="(row, i) in rows" :key="row.id" class="major-row">
        <span class="major-idx">{{ String(i + 1).padStart(2, '0') }}</span>
        <div class="major-main">
          <div class="major-name">{{ row.title }}<span class="tag">{{ row.tag }}</span></div>
          <p class="muted">{{ row.meta }}</p>
        </div>
        <button class="btn secondary" :disabled="row.active" @click="select(row.choice)">
          {{ row.active ? '当前专业' : '选择' }}
        </button>
      </div>
      <p v-if="!rows.length" class="major-empty">
        没有匹配的专业。<template v-if="!live">试试：计算机 / 教育学 / 经管 / 医学。</template>
        <template v-else>换个关键词，或清空搜索查看最近发布的院校专业。</template>
      </p>
    </div>
  </section>
</template>

<style scoped>
.current-card {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}
.major-mark {
  width: 42px;
  height: 42px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 15px;
  font-weight: 600;
}
.current-main {
  flex: 1;
  min-width: 180px;
}
.current-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
}
.current-stats {
  display: flex;
  gap: 24px;
}
.current-stats div {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}
.current-stats b {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
}
.current-stats span {
  font-size: 10px;
  color: var(--c-muted);
}
.live-fields {
  display: flex;
  gap: 12px;
  margin-bottom: 14px;
}
.live-fields .field {
  flex: 0 1 190px;
}
.search-row {
  display: flex;
  gap: 10px;
}
.search-row input {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--c-line);
  border-radius: 8px;
  padding: 9px 12px;
  font-size: 13px;
  color: var(--c-text);
  background: #fff;
}
.search-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.major-list {
  display: flex;
  flex-direction: column;
  margin-top: 4px;
}
.major-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 11px 0;
  box-shadow: inset 0 1px 0 #f1f2f4;
}
.major-row:first-child {
  box-shadow: none;
  padding-top: 8px;
}
.major-idx {
  font-size: 11px;
  color: var(--c-muted);
}
.major-main {
  flex: 1;
  min-width: 0;
}
.major-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}
.major-empty {
  padding: 16px 0 4px;
  font-size: 12px;
  color: var(--c-muted);
}
@media (max-width: 720px) {
  .current-stats {
    gap: 18px;
  }
}
</style>