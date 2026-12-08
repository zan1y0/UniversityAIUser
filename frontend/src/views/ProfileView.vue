<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program } from '../api/generated';
import { majors, majorLabel } from '../domain/majors';
import { professionalCatalog } from '../data/professional-catalog';
import type { MajorChoice } from '../domain/types';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const discipline = ref(app.major?.discipline ?? '计算机');
const year = ref(app.major?.year ?? 2026);
// 左栏学校、右栏专业：先取当年学校名单，再按学校名筛该学校的专业。
const schoolKeyword = ref('');
const school = ref(app.major?.schoolName ?? '');
const schools = ref<string[]>([]);
const programs = ref<Program[]>([]);
const total = ref(0);
const page = ref(1);
const PAGE_SIZE = 20;
const busy = ref(false);
const errorText = ref('');

const current = computed<MajorChoice | null>(() => app.major);
const currentUnits = computed(() =>
  current.value && !current.value.programId
    ? professionalCatalog[current.value.discipline]?.units
    : undefined,
);
const filteredSchools = computed(() => {
  const keyword = schoolKeyword.value.trim();
  return keyword ? schools.value.filter((name) => name.includes(keyword)) : schools.value;
});
const canLoadMore = computed(() => programs.value.length < total.value);

async function loadSchools() {
  try {
    const options = await execute('schoolOptions', { query: { year: Number(year.value) } });
    schools.value = options.schools ?? [];
    // 换年份后原先选中的学校可能不在名单里，清掉避免右栏空着还对不上。
    if (school.value && !schools.value.includes(school.value)) {
      school.value = '';
      programs.value = [];
      total.value = 0;
    }
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '学校名单读取失败，请稍后重试';
  }
}

async function loadPrograms(reset = false) {
  if (!school.value) {
    programs.value = [];
    total.value = 0;
    return;
  }
  if (reset) {
    page.value = 1;
    programs.value = [];
    total.value = 0;
  }
  busy.value = true;
  errorText.value = '';
  try {
    const result = await execute('op019', {
      query: {
        year: Number(year.value),
        school: school.value,
        page: page.value,
        pageSize: PAGE_SIZE,
      },
    });
    programs.value = page.value === 1 ? result.items : [...programs.value, ...result.items];
    total.value = result.total;
  } catch (error) {
    errorText.value = error instanceof ApiError ? error.message : '该校专业目录读取失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

function selectSchool(name: string) {
  school.value = name;
  void loadPrograms(true);
}

function loadMore() {
  page.value += 1;
  void loadPrograms();
}

function select(program: Program) {
  const choice: MajorChoice = {
    discipline: discipline.value,
    label: program.programName,
    programId: program.id,
    schoolName: program.schoolName,
    programName: program.programName,
    year: Number(year.value),
  };
  app.setMajor(choice);
  app.notify(`已把报考专业设为「${program.programName}」，专业课学习只显示这一个专业`);
}

watch(discipline, (value) => {
  if (app.major) app.setMajor({ ...app.major, discipline: value });
});

watch(year, () => {
  void loadSchools();
  void loadPrograms(true);
});

onMounted(() => {
  void loadSchools();
  if (school.value) void loadPrograms(true);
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
          >{{ majorLabel(current.discipline) }}学科 · 选定院校专业后可查看该专业的课程内容</template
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
        <b>{{ professionalCatalog[current.discipline]?.books.length ?? 0 }}</b><span>参考书</span>
      </div>
    </div>
  </section>

  <section class="card">
    <div class="card-heading">
      <h2>报考专业</h2>
      <span class="muted small">左边选学校，右边选专业；选中后立即生效</span>
    </div>

    <div class="live-fields">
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

    <p v-if="errorText" class="search-error">{{ errorText }}</p>

    <div class="major-picker">
      <div class="picker-col">
        <div class="picker-head">
          <b>学校</b>
          <span class="muted small">{{ filteredSchools.length }} / {{ schools.length }} 所</span>
        </div>
        <input
          v-model="schoolKeyword"
          class="picker-search"
          type="search"
          placeholder="搜索学校，如 东南大学"
          aria-label="搜索学校"
        />
        <div class="picker-list" role="listbox" aria-label="学校列表">
          <button
            v-for="name in filteredSchools"
            :key="name"
            type="button"
            role="option"
            class="picker-item"
            :class="{ active: name === school }"
            :aria-selected="name === school"
            @click="selectSchool(name)"
          >
            {{ name }}
          </button>
          <p v-if="!filteredSchools.length" class="muted small picker-empty">
            没有匹配的学校，换个关键词试试。
          </p>
        </div>
      </div>

      <div class="picker-col">
        <div class="picker-head">
          <b>{{ school || '请先选择学校' }}</b>
          <span class="muted small">{{ school && total ? total + ' 个专业' : '' }}</span>
        </div>
        <div class="picker-list" role="listbox" aria-label="专业列表">
          <div
            v-for="program in programs"
            :key="program.id"
            class="picker-program"
            :class="{ active: app.major?.programId === program.id }"
          >
            <div class="picker-program-main">
              <div class="picker-program-name">
                {{ program.programName }}<span class="tag">{{ program.schoolName }}</span>
              </div>
              <p class="muted">
                {{ program.major }} · {{ program.region }} · {{ program.year }} 年 ·
                {{ program.scoreLine === null ? '参考线待公布' : '参考线 ' + program.scoreLine }}
              </p>
            </div>
            <button
              class="btn secondary"
              :disabled="app.major?.programId === program.id"
              @click="select(program)"
            >
              {{ app.major?.programId === program.id ? '当前专业' : '选择' }}
            </button>
          </div>
          <p v-if="school && !programs.length && !busy" class="muted small picker-empty">
            这个学校在 {{ year }} 年没有收录专业，换一所学校或换年份试试。
          </p>
          <p v-if="!school" class="muted small picker-empty">先在左边选一所学校。</p>
          <button v-if="canLoadMore" class="btn secondary picker-more" @click="loadMore">
            {{ busy ? '加载中…' : `加载更多（已显示 ${programs.length} / ${total}）` }}
          </button>
        </div>
      </div>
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
/* 左选学校、右选专业：两栏等高，列表内部滚动，避免学校一千多所把页面拉长。 */
.major-picker {
  display: grid;
  grid-template-columns: minmax(200px, 1fr) minmax(0, 2fr);
  gap: 14px;
  margin-top: 4px;
}
.picker-col {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--c-line);
  border-radius: 10px;
  background: #fbfcfd;
}
.picker-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  font-size: 12.5px;
  color: var(--c-text);
}
.picker-search {
  border: 1px solid var(--c-line);
  border-radius: 8px;
  padding: 7px 10px;
  font-size: 12.5px;
  background: #fff;
  color: var(--c-text);
}
.picker-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 320px;
  overflow-y: auto;
  padding-right: 4px;
}
.picker-item {
  width: 100%;
  padding: 7px 10px;
  border: 1px solid transparent;
  border-radius: 7px;
  background: transparent;
  text-align: left;
  font-size: 12.5px;
  color: var(--c-text);
  cursor: pointer;
}
.picker-item:hover {
  background: #eef6f7;
}
.picker-item.active {
  border-color: var(--c-accent-dark);
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-weight: 600;
}
.picker-program {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 10px;
  border-radius: 8px;
  box-shadow: inset 0 1px 0 #f1f2f4;
}
.picker-program:first-child {
  box-shadow: none;
}
.picker-program.active {
  background: #eef6f7;
}
.picker-program-main {
  flex: 1;
  min-width: 0;
}
.picker-program-name {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}
.picker-program-main .muted {
  margin: 3px 0 0;
  font-size: 11.5px;
}
.picker-empty {
  margin: 6px 0 0;
}
.picker-more {
  margin-top: 8px;
  align-self: flex-start;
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