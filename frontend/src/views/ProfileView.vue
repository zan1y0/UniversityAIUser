<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program, Profile, ProfileInput } from '../api/generated';
import { majors, majorLabel } from '../domain/majors';
import { professionalCatalog } from '../data/professional-catalog';
import type { MajorChoice } from '../domain/types';
import { useAppStore } from '../stores/app';
import { useCatalogStore } from '../stores/catalog';

const app = useAppStore();
const catalog = useCatalogStore();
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
// 报考专业既写进会话缓存（本机立即生效），也写进账号档案（换标签页、换设备都能还原）。
const availableYears = ref<number[]>([]);
const profileDraft = ref<Omit<ProfileInput, 'targetProgramId' | 'version'> | null>(null);
const profileVersion = ref<number | null>(null);
const saving = ref(false);
const saveHint = ref('');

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
    availableYears.value = options.years ?? [];
    // 换年份后原先选中的学校可能不在名单里，清掉避免右栏空着还对不上。
    if (school.value && !schools.value.includes(school.value)) {
      school.value = '';
      programs.value = [];
      total.value = 0;
    }
    if (!schools.value.length)
      errorText.value = `后端没有返回 ${year.value} 年的学校名单，请刷新页面（Ctrl+F5）后重试。`;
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
  void chooseProgram(program);
}

/** 选中项同时落到本机缓存和账号档案，账号保存失败时明确提示。 */
async function chooseProgram(program: Program) {
  applyChoice(program);
  await persistTargetProgram(program.id);
  app.notify(
    saveHint.value || `已把报考专业设为「${program.programName}」并保存到账号，专业课学习只显示这一个专业`,
  );
}

function applyChoice(program: Program) {
  school.value = program.schoolName;
  year.value = program.year;
  discipline.value = disciplineOf(program);
  const choice: MajorChoice = {
    discipline: discipline.value,
    label: program.programName,
    programId: program.id,
    schoolName: program.schoolName,
    programName: program.programName,
    year: program.year,
  };
  app.setMajor(choice);
}

/** 学科门类按专业名归类；识别不出来就保留用户当前选的门类。 */
function disciplineOf(program: Program): string {
  const text = `${program.major}${program.programName}`;
  if (/医学|临床|护理|药学/.test(text)) return '医学';
  if (/教育|心理/.test(text)) return '教育学';
  if (/经济|管理|金融|会计|工商/.test(text)) return '经管';
  if (/计算机|软件|电子信息|自动化|通信|人工智能|网络|数据/.test(text)) return '计算机';
  return discipline.value;
}

function draftOf(profile: Profile): Omit<ProfileInput, 'targetProgramId' | 'version'> {
  return {
    undergraduateMajor: profile.undergraduateMajor,
    targetDate: profile.targetDate,
    dailyMinutes: profile.dailyMinutes,
    timezone: profile.timezone,
    baseline: profile.baseline,
  };
}

async function readProfile(): Promise<Profile | null> {
  const loaded = catalog.profile ?? (await catalog.loadProfile());
  if (!loaded) return null;
  profileVersion.value = loaded.version;
  profileDraft.value = draftOf(loaded);
  return loaded;
}

/** 档案里只有专业 UUID，靠 op021 按年份逐个试，把学校、专业名还原成主页的选中项。 */
async function restoreChoice(programId: string) {
  const candidates = availableYears.value.length ? availableYears.value : [Number(year.value)];
  for (const candidate of candidates) {
    try {
      const facts = await execute('op021', { path: { id: programId }, query: { year: candidate } });
      applyChoice(facts.program);
      return;
    } catch (error) {
      // 年份对不上（404/409）就换下一个年份，其它错误直接放弃还原。
      if (!(error instanceof ApiError && (error.status === 404 || error.status === 409))) return;
    }
  }
}

/** 把当前报考专业写进账号档案；版本冲突时先读最新档案再重试一次。 */
async function persistTargetProgram(programId: string | null, retried = false) {
  if (!profileDraft.value || profileVersion.value === null) {
    saveHint.value = '账号档案还没读到，这次只在本机保存，换设备不会同步。';
    return;
  }
  saving.value = true;
  saveHint.value = '';
  try {
    const saved = await execute('op005', {
      body: { ...profileDraft.value, targetProgramId: programId, version: profileVersion.value },
    });
    profileVersion.value = saved.version;
    profileDraft.value = draftOf(saved);
  } catch (error) {
    const conflict =
      error instanceof ApiError && (error.status === 409 || error.code === 'VERSION_CONFLICT');
    if (conflict && !retried) {
      const fresh = await catalog.loadProfile();
      if (fresh) {
        profileVersion.value = fresh.version;
        profileDraft.value = draftOf(fresh);
        saving.value = false;
        await persistTargetProgram(programId, true);
        return;
      }
    }
    saveHint.value = `已在本机生效，但没能保存到账号：${
      error instanceof ApiError ? error.message : '请稍后重试'
    }`;
  } finally {
    saving.value = false;
  }
}

// 进页面时读账号档案：档案里已有目标专业而本机没有，就还原成选中状态。
async function syncProfile() {
  try {
    const loaded = await readProfile();
    if (!loaded?.targetProgramId) return;
    if (loaded.targetProgramId === app.major?.programId) return;
    await restoreChoice(loaded.targetProgramId);
    if (school.value) void loadPrograms(true);
  } catch {
    // 档案读取失败不影响本机选择，留在本地缓存继续用。
  }
}

watch(discipline, (value) => {
  if (app.major) app.setMajor({ ...app.major, discipline: value });
});

watch(year, () => {
  void loadSchools();
  void loadPrograms(true);
});

onMounted(() => {
  void loadSchools().then(() => syncProfile());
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
      <span class="muted small">{{
        saving ? '正在保存到账号…' : '左侧选学校，右侧选专业；选中后立即生效并保存到账号'
      }}</span>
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
  .current-stats {
    gap: 18px;
  }
}
</style>
