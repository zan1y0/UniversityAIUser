<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program } from '../api/generated';
import { majorLabel } from '../domain/majors';
import type { MajorChoice } from '../domain/types';
import { useAppStore } from '../stores/app';
import { useCatalogStore } from '../stores/catalog';

const app = useAppStore();
const catalog = useCatalogStore();
const undergraduateSchool = ref('');
const undergraduateMajor = ref('');
const educationLoading = ref(true);
const educationSaving = ref(false);
const educationMessage = ref('');
const educationError = ref('');

async function loadEducation() {
  educationLoading.value = true;
  educationError.value = '';
  try {
    const profile = await execute('op004', {});
    undergraduateSchool.value = profile.undergraduateSchool ?? '';
    undergraduateMajor.value =
      profile.undergraduateMajor === '尚未填写' ? '' : profile.undergraduateMajor;
  } catch (error) {
    educationError.value = error instanceof Error ? error.message : '本科资料读取失败';
  } finally {
    educationLoading.value = false;
  }
}

async function saveEducation() {
  const school = undergraduateSchool.value.trim();
  const major = undergraduateMajor.value.trim();
  if (!school || !major || educationSaving.value) return;
  educationSaving.value = true;
  educationError.value = '';
  educationMessage.value = '';
  try {
    const profile = await execute('op004', {});
    const saved = await execute('op005', {
      body: {
        undergraduateSchool: school,
        undergraduateMajor: major,
        targetProgramId: profile.targetProgramId,
        targetDate: profile.targetDate,
        dailyMinutes: profile.dailyMinutes,
        timezone: profile.timezone,
        baseline: profile.baseline,
        version: profile.version,
      },
    });
    catalog.collect(saved);
    undergraduateSchool.value = saved.undergraduateSchool ?? school;
    undergraduateMajor.value = saved.undergraduateMajor;
    educationMessage.value = '本科资料已保存，可用于个性化院校推荐。';
  } catch (error) {
    educationError.value = error instanceof Error ? error.message : '本科资料保存失败，请重试';
  } finally {
    educationSaving.value = false;
  }
}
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
const initializing = ref(true);
let programRequest = 0;
let schoolRequest = 0;
const errorText = ref('');
// 账号保存成功后再更新会话缓存，刷新主页时以账号档案为准。
const saving = computed(() => app.targetSaving);
const saveHint = ref('');

const current = computed<MajorChoice | null>(() => app.major);
const filteredSchools = computed(() => {
  const keyword = schoolKeyword.value.trim();
  return keyword ? schools.value.filter((name) => name.includes(keyword)) : schools.value;
});
const canLoadMore = computed(() => programs.value.length < total.value);

async function loadSchools() {
  const request = ++schoolRequest;
  const requestedYear = Number(year.value);
  try {
    const options = await execute('schoolOptions', { query: { year: requestedYear } });
    if (request !== schoolRequest) return;
    schools.value = options.schools ?? [];
    // 换年份后原先选中的学校可能不在名单里，清掉避免右栏空着还对不上。
    if (school.value && !schools.value.includes(school.value)) {
      school.value = '';
      programs.value = [];
      total.value = 0;
    }
    if (!schools.value.length)
      errorText.value = `后端没有返回 ${year.value} 年的学校名单，请刷新页面（Ctrl+F5）后重试。`;
  } catch (error) {
    if (request !== schoolRequest) return;
    errorText.value = error instanceof ApiError ? error.message : '学校名单读取失败，请稍后重试';
  }
}

async function loadPrograms(reset = false) {
  const request = ++programRequest;
  if (!school.value) {
    programs.value = [];
    total.value = 0;
    busy.value = false;
    return;
  }
  const requestedPage = reset ? 1 : page.value + 1;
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
        schoolExact: true,
        page: requestedPage,
        pageSize: PAGE_SIZE,
      },
    });
    if (request !== programRequest) return;
    page.value = requestedPage;
    programs.value = requestedPage === 1 ? result.items : [...programs.value, ...result.items];
    total.value = result.total;
  } catch (error) {
    if (request !== programRequest) return;
    errorText.value =
      error instanceof ApiError ? error.message : '该校专业目录读取失败，请稍后重试';
  } finally {
    if (request === programRequest) busy.value = false;
  }
}

function selectSchool(name: string) {
  school.value = name;
  void loadPrograms(true);
}

function loadMore() {
  if (busy.value || !canLoadMore.value) return;
  void loadPrograms();
}

function select(program: Program) {
  void chooseProgram(program);
}

/** 主页和搜索详情共用数据库保存流程，保存失败时保留原目标。 */
async function chooseProgram(program: Program) {
  if (saving.value || initializing.value) return;
  saveHint.value = '';
  try {
    await app.selectTargetProgram(program);
    school.value = program.schoolName;
    year.value = program.year;
    app.notify(`已将「${program.schoolName} · ${program.programName}」设为目标报考专业`);
  } catch (error) {
    saveHint.value = `报考专业未保存，请重新选择：${error instanceof Error ? error.message : '请稍后重试'}`;
  }
}

async function syncProfile() {
  try {
    await app.restoreTargetProgram(true);
    school.value = app.major?.schoolName ?? '';
    year.value = app.major?.year ?? year.value;
  } catch {
    saveHint.value = app.targetError || '目标报考专业读取失败，请重试';
  }
}

watch(year, async () => {
  if (initializing.value) return;
  programRequest++;
  programs.value = [];
  total.value = 0;
  await loadSchools();
  await loadPrograms(true);
});

onMounted(async () => {
  void loadEducation();
  await loadSchools();
  await syncProfile();
  await loadSchools();
  await loadPrograms(true);
  initializing.value = false;
});
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>个人主页</h1>
      <p class="muted">在全文搜索中找到院校专业，进入详情后设为目标报考专业，即可在这里查看。</p>
    </div>
    <span class="date-label">{{
      new Date().toLocaleDateString('zh-CN', { month: 'long', day: 'numeric', weekday: 'long' })
    }}</span>
  </div>

  <section class="card">
    <div class="card-heading">
      <h2>本科教育信息</h2>
      <RouterLink class="btn secondary" to="/schools/recommendations">个性化院校推荐</RouterLink>
    </div>
    <p class="muted">填写本科就读院校与专业，保存到账号资料，推荐时自动读取。</p>
    <form class="education-form" @submit.prevent="saveEducation">
      <label class="field">
        <span>本科院校</span>
        <input
          v-model="undergraduateSchool"
          maxlength="100"
          required
          placeholder="请输入本科就读院校"
          :disabled="educationLoading || educationSaving"
        />
      </label>
      <label class="field">
        <span>本科专业</span>
        <input
          v-model="undergraduateMajor"
          maxlength="100"
          required
          placeholder="例如：计算机科学与技术"
          :disabled="educationLoading || educationSaving"
        />
      </label>
      <button
        class="btn"
        :disabled="
          educationLoading ||
          educationSaving ||
          !undergraduateSchool.trim() ||
          !undergraduateMajor.trim()
        "
      >
        {{ educationSaving ? '保存中…' : '保存本科信息' }}
      </button>
    </form>
    <p v-if="educationMessage" role="status" class="muted">{{ educationMessage }}</p>
    <p v-if="educationError" role="alert" class="search-error">
      {{ educationError }}
      <button class="text-btn" type="button" @click="loadEducation">重新读取</button>
    </p>
  </section>

  <section class="card current-card">
    <span class="major-mark">{{ (current?.label ?? '未')[0] }}</span>
    <div class="current-main">
      <div class="current-title">{{ current?.label ?? '还没有选择报考专业' }}</div>
      <p class="muted">
        <template v-if="!current">通过全文搜索选择院校专业，保存后会在这里显示。</template>
        <template v-else-if="current.programId"
          >{{ current.schoolName }} · {{ majorLabel(current.discipline) }} ·
          {{ current.year }} 年</template
        >
        <template v-else
          >{{ majorLabel(current.discipline) }}学科 · 选定院校专业后可查看该专业的课程内容</template
        >
      </p>
    </div>
    <RouterLink to="/search?type=MAJOR" class="btn secondary">搜索院校专业</RouterLink>
    <RouterLink v-if="current?.programId" to="/professional-courses" class="btn secondary">
      查看专业课知识体系
    </RouterLink>
  </section>

  <section class="card">
    <div class="card-heading">
      <h2>报考专业</h2>
      <span class="muted small">{{
        saving ? '正在保存到账号…' : '左侧选学校，右侧选专业；保存成功后生效'
      }}</span>
    </div>

    <div class="live-fields">
      <label class="field">
        <span>考试年份</span>
        <input
          v-model.number="year"
          type="number"
          min="2000"
          max="2100"
          :disabled="initializing || saving"
        />
      </label>
    </div>

    <p v-if="errorText" class="search-error">{{ errorText }}</p>
    <p v-if="saveHint" class="search-error">{{ saveHint }}</p>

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
            :disabled="saving || initializing"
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
              :disabled="saving || initializing || busy || app.major?.programId === program.id"
              @click="select(program)"
            >
              {{ app.major?.programId === program.id ? '当前专业' : '选择' }}
            </button>
          </div>
          <p v-if="school && !programs.length && !busy" class="muted small picker-empty">
            这个学校在 {{ year }} 年没有收录专业，换一所学校或换年份试试。
          </p>
          <p v-if="!school" class="muted small picker-empty">先在左边选一所学校。</p>
          <button
            v-if="canLoadMore"
            class="btn secondary picker-more"
            :disabled="busy"
            @click="loadMore"
          >
            {{ busy ? '加载中…' : `加载更多（已显示 ${programs.length} / ${total}）` }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.education-form {
  display: flex;
  align-items: end;
  gap: 12px;
  flex-wrap: wrap;
}
.education-form .field {
  flex: 1 1 220px;
}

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
  background: #fcfcfc;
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
  background: #f7f1ee;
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
  background: #f7f1ee;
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
  .major-picker {
    grid-template-columns: minmax(0, 1fr);
  }
  .current-stats {
    gap: 18px;
  }
}
</style>
