<script setup lang="ts">
import { debounce } from '../composables/useClickGuard';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, onBeforeUnmount, watch, reactive, ref } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program, ProgramComparison, ProgramFacts } from '../api/generated';

const view = ref<'list' | 'compare'>('list');
const year = ref(new Date().getFullYear() + 1);
const form = reactive({
  major: '计算机技术',
  region: '全部地区',
  score: 340,
  difficulty: 'all',
});
const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle');
const errorText = ref('');
const items = ref<Program[]>([]);
const selected = ref<Program[]>([]);
const comparison = ref<ProgramComparison | null>(null);
const compareError = ref('');

const difficultyText: Record<string, string> = { easy: '稳妥', medium: '匹配', hard: '冲刺' };
const difficultyTag: Record<string, string> = { hard: 'orange', medium: '', easy: 'green' };
const tierOrder = ['hard', 'medium', 'easy'];
const regionOptions = ref<string[]>([
  '全部地区',
  '华东',
  '华北',
  '华南',
  '华中',
  '西南',
  '西北',
  '东北',
]);
const majorOptions = ref<string[]>([]);
const yearOptions = ref<number[]>([]);
const optionsError = ref('');

async function loadOptions() {
  optionsError.value = '';
  try {
    const opts = await execute('schoolOptions', { query: { year: Number(year.value) } });
    yearOptions.value = opts.years;
    if (opts.selectedYear) year.value = opts.selectedYear;
    regionOptions.value = ['全部地区', ...opts.regions];
    majorOptions.value = opts.majors;
    if (form.region !== '全部地区' && !opts.regions.includes(form.region)) form.region = '全部地区';
  } catch (error) {
    optionsError.value =
      error instanceof ApiError ? error.message : '院校库筛选项读取失败，先按默认值查询';
  }
}

const canCompare = computed(() => selected.value.length >= 2);
const groups = computed(() =>
  tierOrder
    .map((key) => ({
      key,
      label: difficultyText[key] ?? key,
      items: items.value
        .filter((p) => p.difficulty === key)
        .sort((a, b) => (b.scoreLine ?? -1) - (a.scoreLine ?? -1)),
    }))
    .filter((group) => group.items.length > 0),
);

function metaOf(p: Program): string[] {
  return [
    p.region || '地区待补充',
    p.major || p.programName,
    p.admissionRatio ? `报录比 ${p.admissionRatio}:1` : '报录比待补充',
  ];
}

const gapOf = (p: Program) => (p.scoreLine === null ? null : form.score - p.scoreLine);
function gapText(p: Program) {
  const gap = gapOf(p);
  return gap === null ? '—' : `${gap > 0 ? '+' : ''}${gap}`;
}
function gapClass(p: Program) {
  const gap = gapOf(p);
  return gap === null ? '' : gap >= 0 ? 'ok' : 'warn';
}

let searchSequence = 0;
async function search() {
  const sequence = ++searchSequence;
  status.value = 'loading';
  errorText.value = '';
  try {
    const query: {
      year: number;
      major?: string;
      region?: string;
      score?: number;
      difficulty?: 'easy' | 'medium' | 'hard';
      page?: number;
      pageSize?: number;
    } = { year: year.value, page: 1, pageSize: 20 };
    if (form.major.trim()) query.major = form.major.trim();
    if (form.region !== '全部地区') query.region = form.region;
    if (form.score) query.score = Number(form.score);
    if (form.difficulty !== 'all') query.difficulty = form.difficulty as 'easy' | 'medium' | 'hard';
    const data = await execute('op019', { query });
    if (sequence !== searchSequence) return;
    items.value = data.items;
    comparison.value = null;
    status.value = 'ready';
  } catch (error) {
    if (sequence !== searchSequence) return;
    errorText.value = error instanceof ApiError ? error.message : '查询失败，请稍后重试';
    status.value = 'error';
  }
}

function toggle(p: Program) {
  const index = selected.value.findIndex((p2) => p2.id === p.id);
  if (index >= 0) selected.value.splice(index, 1);
  else if (selected.value.length < 4) selected.value.push(p);
}

function isSelected(p: Program) {
  return selected.value.some((p2) => p2.id === p.id);
}

async function compare() {
  if (!canCompare.value) return;
  compareError.value = '';
  try {
    comparison.value = await execute('op022', {
      body: { programIds: selected.value.map((p) => p.id), year: year.value },
    });
  } catch (error) {
    compareError.value = error instanceof ApiError ? error.message : '对比失败，请稍后重试';
  }
}

async function openCompare() {
  if (!canCompare.value) return;
  await compare();
  if (comparison.value) {
    view.value = 'compare';
    window.scrollTo({ top: 0 });
  }
}

function metricOf(fact: ProgramFacts, type: 'scoreLine' | 'enrollment' | 'admissionRatio') {
  const hits = fact.metrics.filter((m) => m.type === type && m.value !== null);
  if (!hits.length) return null;
  return hits.reduce((a, b) => (b.year > a.year ? b : a)).value;
}
function metricText(
  fact: ProgramFacts,
  type: 'scoreLine' | 'enrollment' | 'admissionRatio',
  suffix = '',
) {
  const value = metricOf(fact, type);
  return value === null ? '—' : `${value}${suffix}`;
}

const FIELD_LABELS: Record<string, string> = {
  scoreLine: '分数线',
  enrollment: '招生人数',
  admissionRatio: '报录比',
};
function missingText(fact: ProgramFacts) {
  if (!fact.missingFields.length) return '—';
  return fact.missingFields.map((f) => FIELD_LABELS[f] ?? f).join('、');
}

const delayedSearch = debounce(search, 400);
watch(
  () => [year.value, form.major, form.score, form.region, form.difficulty],
  () => {
    searchSequence++;
    delayedSearch();
  },
);
onMounted(() => {
  void loadOptions();
  void search();
});
onBeforeUnmount(() => {
  searchSequence++;
  delayedSearch.cancel();
});
</script>

<template>
  <section v-show="view === 'list'">
    <WorkspacePanels
      :tabs="[
        { id: 'main', label: '院校筛选' },
        { id: 'secondary', label: '院校对比' },
      ]"
      ><template #main
        ><div class="panel-content">
          <section class="card school-filters">
            <div class="dash-toolbar school-filters-row">
              <label class="field">
                <span>本科 / 目标专业</span>
                <input v-model="form.major" list="major-options" placeholder="例如：计算机技术" />
                <datalist id="major-options">
                  <option v-for="m in majorOptions" :key="m" :value="m"></option>
                </datalist>
              </label>
              <label class="field">
                <span>参考分数</span>
                <input v-model.number="form.score" type="number" min="0" max="500" />
              </label>
              <label class="field">
                <span>意向地区</span>
                <select v-model="form.region">
                  <option v-for="r in regionOptions" :key="r" :value="r">{{ r }}</option>
                </select>
              </label>
              <label class="field">
                <span>目标梯度</span>
                <select v-model="form.difficulty">
                  <option value="all">全部梯度</option>
                  <option value="easy">稳妥</option>
                  <option value="medium">匹配</option>
                  <option value="hard">冲刺</option>
                </select>
              </label>
              <label class="field">
                <span>招生年份</span>
                <select v-if="yearOptions.length" v-model.number="year" @change="loadOptions">
                  <option v-for="y in yearOptions" :key="y" :value="y">{{ y }}</option>
                </select>
                <input v-else v-model.number="year" type="number" min="2000" max="2100" />
              </label>
              <button class="btn" :disabled="status === 'loading'" @click="search">
                {{ status === 'loading' ? '查询中…' : '查询推荐' }}
              </button>
            </div>
            <p class="school-note">
              分数与报录比来自接口返回的院校库；缺失字段会标记为「待补充」，不参与推断。
            </p>
            <p v-if="optionsError" class="dash-error">{{ optionsError }}</p>
          </section>

          <section class="card">
            <div class="card-heading">
              <h2>推荐院校</h2>
              <span class="muted small">{{ items.length }} 条 · 按梯队分组</span>
            </div>
            <div v-if="status === 'error'" class="dash-empty">
              <h3>这一次没有取到院校数据</h3>
              <p>{{ errorText }}</p>
              <button class="btn secondary" @click="search">重试</button>
            </div>
            <div v-else-if="status === 'loading'" class="dash-empty">
              <h3>正在按你的条件筛选</h3>
              <p>接口返回后会按分数线、招生人数与地区列出候选。</p>
            </div>
            <div v-else-if="!items.length" class="dash-empty">
              <h3>还没有查询结果</h3>
              <p>填写专业与参考分后点「查询推荐」，这里会按梯度列出院校。</p>
              <button class="btn" @click="search">查询推荐</button>
            </div>
            <div v-else class="dash-list">
              <div v-for="group in groups" :key="group.key" class="school-group">
                <div class="group-head">
                  <span class="tier-dot" :class="group.key"></span>
                  <b>{{ group.label }}</b>
                  <span class="group-count">{{ group.items.length }} 所</span>
                </div>
                <div v-for="p in group.items" :key="p.id" class="dash-row">
                  <div class="dash-row-main">
                    <div class="dash-row-title">
                      {{ p.schoolName }}
                      <span class="tag" :class="difficultyTag[p.difficulty]">{{
                        difficultyText[p.difficulty] || p.difficulty
                      }}</span>
                    </div>
                    <div class="dash-row-meta">{{ metaOf(p).join(' · ') }}</div>
                  </div>
                  <div class="dash-row-col">
                    <span>参考线</span>
                    <b>{{ p.scoreLine ?? '—' }}</b>
                  </div>
                  <div class="dash-row-col">
                    <span>招生</span>
                    <b>{{ p.enrollment ?? '—' }}</b>
                  </div>
                  <div class="dash-row-col">
                    <span>分数差</span>
                    <b :class="gapClass(p)">{{ gapText(p) }}</b>
                  </div>
                  <button
                    class="btn secondary dash-row-btn"
                    :class="{ 'is-on': isSelected(p) }"
                    @click="toggle(p)"
                  >
                    {{ isSelected(p) ? '已加入' : '加入对比' }}
                  </button>
                </div>
              </div>
            </div>
          </section>
        </div></template
      ><template #secondary
        ><div class="panel-content panel-grid">
          <section class="card rail-card">
            <div class="card-heading">
              <h2>对比清单</h2>
              <span class="muted small">{{ selected.length }} / 4</span>
            </div>
            <p v-if="!selected.length" class="muted small">
              还没有加入院校。在左侧列表点「加入对比」，最多 4 所。
            </p>
            <div v-else class="rail-list">
              <div v-for="p in selected" :key="p.id" class="rail-item">
                <div>
                  <b>{{ p.schoolName }}</b>
                  <span>{{ p.programName }}</span>
                </div>
                <button class="text-btn" @click="toggle(p)">移除</button>
              </div>
            </div>
            <button class="btn secondary stretch" :disabled="!canCompare" @click="openCompare">
              查看对比
            </button>
            <p v-if="compareError" class="dash-error">{{ compareError }}</p>
            <p v-else-if="selected.length === 1" class="muted small">至少选 2 所才能对比。</p>
          </section>
          <section class="card rail-card">
            <div class="card-heading"><h2>择校提醒</h2></div>
            <ul class="rail-notes">
              <li>分数线为院校公开信息，以当年公告为准。</li>
              <li>报录比反映竞争强度，不代表个人录取概率。</li>
              <li>冲刺 / 稳妥 / 保底建议各选 1–2 所，形成梯度。</li>
            </ul>
          </section>
        </div></template
      ></WorkspacePanels
    >
  </section>

  <section v-show="view === 'compare'">
    <div class="dash-notice school-cmp-notice">
      <strong>录取概率暂不可计算</strong>
      <p>需要同口径的真实招生数据、考生信息与已验证模型。当前不提供虚构的录取百分比。</p>
    </div>

    <section class="card">
      <div class="card-heading">
        <h2>
          院校对比
          <span class="muted small"
            >{{ comparison?.year }} 年 · {{ comparison?.programs.length }} 所</span
          >
        </h2>
        <button class="text-btn" @click="view = 'list'">返回院校列表</button>
      </div>
      <div v-if="comparison" class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>对比项</th>
              <th v-for="fact in comparison.programs" :key="fact.program.id">
                {{ fact.program.schoolName }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td>专业</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                {{ fact.program.major || fact.program.programName }}
              </td>
            </tr>
            <tr>
              <td>分数线</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                {{ metricText(fact, 'scoreLine') }}
              </td>
            </tr>
            <tr>
              <td>分数差</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                <span :class="gapClass(fact.program)">{{ gapText(fact.program) }}</span>
              </td>
            </tr>
            <tr>
              <td>招生人数</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                {{ metricText(fact, 'enrollment') }}
              </td>
            </tr>
            <tr>
              <td>报录比</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                {{ metricText(fact, 'admissionRatio', ':1') }}
              </td>
            </tr>
            <tr>
              <td>缺失字段</td>
              <td v-for="fact in comparison.programs" :key="fact.program.id">
                {{ missingText(fact) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </section>
</template>

<style scoped>
.school-filters {
  padding: 16px 18px;
}
.school-filters-row {
  grid-template-columns: repeat(5, minmax(0, 1fr)) auto;
}
.school-note {
  margin: 12px 0 0;
  padding-top: 10px;
  border-top: 1px dashed var(--c-line);
  font-size: 11px;
  color: var(--c-muted-2);
}
.school-group + .school-group {
  margin-top: 2px;
}
.group-head {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 -8px;
  padding: 7px 8px;
  border-radius: 6px;
  background: #f7fafc;
  font-size: 11.5px;
  color: var(--c-text);
}
.group-head b {
  font-size: 11.5px;
  font-weight: 600;
}
.group-count {
  margin-left: auto;
  font-size: 11px;
  color: var(--c-muted-2);
}
.tier-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}
.tier-dot.hard {
  background: #d97706;
}
.tier-dot.medium {
  background: var(--c-accent);
}
.tier-dot.easy {
  background: #2f7d5d;
}
.school-cmp-notice {
  margin: 0 0 18px;
}
.table-wrap .ok {
  color: #047857;
  font-weight: 600;
}
.table-wrap .warn {
  color: #b45309;
  font-weight: 600;
}
.table-wrap table {
  table-layout: fixed;
}
.table-wrap th:first-child,
.table-wrap td:first-child {
  width: 112px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.is-on {
  border-color: var(--c-accent) !important;
  color: var(--c-accent-dark) !important;
  background: var(--c-accent-soft) !important;
}
</style>
