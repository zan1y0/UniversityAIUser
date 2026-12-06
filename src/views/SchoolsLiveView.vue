<script setup lang="ts">
import { debounce } from '../composables/useClickGuard';
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Program, ProgramComparison, ProgramFacts } from '../api/generated';
import { provinceOptions } from '../domain/regions';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const view = ref<'list' | 'compare'>('list');
const year = ref(new Date().getFullYear());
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
const tierOrder = ['hard', 'medium', 'easy'] as const;
const tierLabel: Record<string, string> = { hard: '冲刺', medium: '匹配', easy: '稳妥' };
const regions = provinceOptions;

const canCompare = computed(() => selected.value.length >= 2);

const groups = computed(() =>
  tierOrder
    .map((key) => ({
      key,
      label: tierLabel[key],
      rows: items.value
        .filter((p) => p.difficulty === key)
        .slice()
        .sort((a, b) => (b.scoreLine ?? 0) - (a.scoreLine ?? 0)),
    }))
    .filter((g) => g.rows.length > 0),
);

function gapOf(p: Program): number | null {
  if (p.scoreLine === null || p.scoreLine === undefined) return null;
  return Number(form.score) - p.scoreLine;
}

function gapText(p: Program): string {
  const gap = gapOf(p);
  if (gap === null) return '—';
  return gap >= 0 ? `+${gap}` : `${gap}`;
}

function gapClass(p: Program): string {
  const gap = gapOf(p);
  if (gap === null) return '';
  return gap >= 0 ? 'ok' : 'warn';
}

function metaOf(p: Program): string[] {
  return [
    p.region || '地区待补充',
    p.major || p.programName,
    p.admissionRatio ? `报录比 ${p.admissionRatio}:1` : '报录比待补充',
  ];
}

const FIELD_LABELS: Record<string, string> = {
  scoreLine: '分数线',
  enrollment: '招生人数',
  admissionRatio: '报录比',
};

function metricOf(
  fact: ProgramFacts,
  type: 'scoreLine' | 'enrollment' | 'admissionRatio',
): number | null {
  const rows = fact.metrics.filter((m) => m.type === type && m.value !== null);
  if (!rows.length) return null;
  return rows.reduce((best, cur) => (cur.year > best.year ? cur : best)).value;
}

function metricText(
  fact: ProgramFacts,
  type: 'scoreLine' | 'enrollment' | 'admissionRatio',
  suffix = '',
): string {
  const value = metricOf(fact, type);
  return value === null ? '—' : `${value}${suffix}`;
}

function missingText(fact: ProgramFacts): string {
  if (!fact.missingFields.length) return '—';
  return fact.missingFields.map((f) => FIELD_LABELS[f] ?? f).join('、');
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

async function copyId(p: Program) {
  try {
    await navigator.clipboard.writeText(p.id);
    app.notify('院校专业 UUID 已复制，可填入复试训练');
  } catch {
    app.notify('复制失败，可手动选中 UUID 复制');
  }
}

async function openCompare() {
  if (!canCompare.value) return;
  compareError.value = '';
  try {
    comparison.value = await execute('op022', {
      body: { programIds: selected.value.map((p) => p.id), year: year.value },
    });
    view.value = 'compare';
    window.scrollTo({ top: 0 });
  } catch (error) {
    compareError.value = error instanceof ApiError ? error.message : '对比失败，请稍后重试';
  }
}

const delayedSearch = debounce(search, 400);
watch(
  () => [year.value, form.major, form.score, form.region, form.difficulty],
  () => {
    searchSequence++;
    delayedSearch();
  },
);
onMounted(search);
onBeforeUnmount(() => {
  searchSequence++;
  delayedSearch.cancel();
});
</script>

<template>
  <div class="school-page">
    <section v-show="view === 'list'">
      <section class="card school-filters">
        <div class="dash-toolbar">
          <label class="field">
            <span>本科 / 目标专业</span>
            <input v-model="form.major" placeholder="例如：计算机技术" />
          </label>
          <label class="field">
            <span>参考分数</span>
            <input v-model.number="form.score" type="number" min="0" max="500" />
          </label>
          <label class="field">
            <span>意向地区</span>
            <select v-model="form.region">
              <option v-for="r in regions" :key="r" :value="r">{{ r }}</option>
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
          <label class="field field-narrow">
            <span>招生年份</span>
            <input v-model.number="year" type="number" min="2000" max="2100" />
          </label>
          <button class="btn" :disabled="status === 'loading'" v-debounce:300="search">
            {{ status === 'loading' ? '查询中…' : '查询推荐' }}
          </button>
        </div>
      </section>

      <div class="dash-body">
        <section class="card dash-main">
          <div class="card-heading">
            <h2>院校推荐</h2>
            <span class="muted small">{{ items.length }} 条 · 按梯队分组</span>
          </div>

          <div v-if="status === 'error'" class="dash-empty">
            <h3>这一次没有取到院校数据</h3>
            <p>{{ errorText }}</p>
            <button class="btn secondary" v-debounce:300="search">重试</button>
          </div>
          <div v-else-if="status === 'loading'" class="dash-empty">
            <h3>正在按你的条件筛选</h3>
            <p>接口返回后会按冲刺、匹配、稳妥分组列出候选。</p>
          </div>
          <div v-else-if="!items.length" class="dash-empty">
            <h3>还没有查询结果</h3>
            <p>填写专业与参考分后点「查询推荐」，这里会按梯队列出院校。</p>
            <button class="btn" v-debounce:300="search">查询推荐</button>
          </div>
          <template v-else>
            <div v-for="g in groups" :key="g.key" class="school-group">
              <div class="group-head">
                <span class="tier-dot" :class="g.key"></span>
                <span class="group-label">{{ g.label }}</span>
                <span class="group-count">{{ g.rows.length }} 所</span>
              </div>
              <div class="school-scroll">
                <div v-for="p in g.rows" :key="p.id" class="dash-row">
                  <div class="dash-row-main">
                    <div class="dash-row-title">
                      {{ p.schoolName }}
                      <span class="tag">{{ difficultyText[p.difficulty] || p.difficulty }}</span>
                    </div>
                    <div class="dash-row-meta">{{ metaOf(p).join(' · ') }}</div>
                    <div
                      class="dash-row-id"
                      title="点击复制 UUID，可粘贴到复试训练的院校专业 ID"
                      @click="copyId(p)"
                    >
                      {{ p.id }}
                    </div>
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
          </template>
        </section>

        <aside class="dash-rail">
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
            <button class="btn secondary block" :disabled="!canCompare" @click="openCompare">
              查看对比
            </button>
            <p v-if="compareError" class="dash-error">{{ compareError }}</p>
            <p v-else-if="selected.length === 1" class="muted small">至少选 2 所才能对比。</p>
          </section>

          <section class="card rail-card">
            <div class="card-heading"><h2>择校提醒</h2></div>
            <ul class="rail-notes">
              <li>分数线为公开信息整理，以院校当年公告为准。</li>
              <li>报录比反映竞争强度，不代表个人录取概率。</li>
              <li>冲刺 / 匹配 / 稳妥建议各选 1–2 所，形成梯度。</li>
            </ul>
          </section>
        </aside>
      </div>
    </section>

    <section v-show="view === 'compare'" class="school-compare">
      <div class="card-heading">
        <h2>院校对比</h2>
        <button class="btn secondary" @click="view = 'list'">返回院校列表</button>
      </div>
      <p class="dash-notice school-cmp-notice">
        录取概率暂不可计算：需要同口径的真实招生数据、考生信息与已验证模型。当前不提供虚构的录取百分比，仅展示分数差与风险提示。
      </p>
      <div v-if="!comparison" class="dash-empty">
        <h3>还没有可对比的院校</h3>
        <p>回到列表，把 2–4 所院校加入对比后再查看。</p>
        <button class="btn" @click="view = 'list'">返回院校列表</button>
      </div>
      <div v-else class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>对比项</th>
              <th v-for="f in comparison.programs" :key="f.program.id">
                {{ f.program.schoolName }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th>专业</th>
              <td v-for="f in comparison.programs" :key="f.program.id">{{ f.program.major }}</td>
            </tr>
            <tr>
              <th>分数线</th>
              <td v-for="f in comparison.programs" :key="f.program.id">
                {{ metricText(f, 'scoreLine') }}
              </td>
            </tr>
            <tr>
              <th>分数差</th>
              <td v-for="f in comparison.programs" :key="f.program.id">
                <span :class="gapClass(f.program)">{{ gapText(f.program) }}</span>
              </td>
            </tr>
            <tr>
              <th>招生人数</th>
              <td v-for="f in comparison.programs" :key="f.program.id">
                {{ metricText(f, 'enrollment') }}
              </td>
            </tr>
            <tr>
              <th>报录比</th>
              <td v-for="f in comparison.programs" :key="f.program.id">
                {{ metricText(f, 'admissionRatio', ':1') }}
              </td>
            </tr>
            <tr>
              <th>缺失字段</th>
              <td v-for="f in comparison.programs" :key="f.program.id">{{ missingText(f) }}</td>
            </tr>
          </tbody>
        </table>
        <p class="table-note">
          数据年份 {{ comparison.year }}；「分数差」= 你的参考分 {{ form.score }} −
          该校分数线，正值表示高于参考线。
        </p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.school-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.school-filters {
  padding: 16px 18px;
}
.school-filters .dash-toolbar {
  grid-template-columns: repeat(5, minmax(0, 1fr)) auto;
  align-items: end;
  gap: 12px;
}
.school-group + .school-group {
  margin-top: 6px;
}
.group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 -8px 4px;
  padding: 6px 8px;
  border-radius: 6px;
  background: #f7fafc;
  font-size: 12px;
}
.group-label {
  font-weight: 600;
  color: var(--c-text, #243447);
}
.group-count {
  margin-left: auto;
  font-size: 11px;
  color: var(--c-muted-2, #7d8e9d);
}
.tier-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c-accent, #4c9caa);
}
.tier-dot.hard {
  background: #d97706;
}
.tier-dot.medium {
  background: var(--c-accent, #4c9caa);
}
.tier-dot.easy {
  background: #2f7d5d;
}
/* 标题条与梯队条贴合：抵掉 live 主题默认的 18px margin 与 16px flex gap */
.school-page .dash-body > .dash-main {
  gap: 10px;
}
.school-page .dash-main > .card-heading {
  margin-bottom: 0;
}
/* 每档固定露出 5 整行，第 6 行不露头；行高写死，其余在组内滚动；滚动条默认透明 */
.school-scroll {
  --row-h: 76px;
  max-height: calc(var(--row-h) * 5);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-right: 4px;
  scrollbar-width: thin;
  scrollbar-color: transparent transparent;
}
.school-scroll .dash-row {
  height: var(--row-h);
  box-sizing: border-box;
  padding: 0;
  border-top: 1px solid #f1f2f4;
}
.school-scroll .dash-row:first-child {
  border-top: 0;
}
.school-scroll .dash-row-meta {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.school-scroll .dash-row-id {
  margin-top: 2px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11px;
  line-height: 1.4;
  color: #4b5563;
  letter-spacing: 0.02em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  cursor: pointer;
}
.school-scroll .dash-row-id:hover {
  color: var(--c-text);
  text-decoration: underline dotted;
}
.school-scroll:hover {
  scrollbar-color: rgba(148, 166, 180, 0.55) transparent;
}
.school-scroll::-webkit-scrollbar {
  width: 8px;
}
.school-scroll::-webkit-scrollbar-track {
  background: transparent;
}
.school-scroll::-webkit-scrollbar-thumb {
  background: transparent;
  border-radius: 8px;
}
.school-scroll:hover::-webkit-scrollbar-thumb {
  background: rgba(148, 166, 180, 0.55);
}
.ok {
  color: #047857;
}
.warn {
  color: #b45309;
}
.school-cmp-notice {
  margin: 0 0 18px;
}
.school-compare .card-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.table-wrap table {
  table-layout: fixed;
}
.table-wrap th:first-child {
  width: 112px;
}
.table-note {
  margin: 10px 0 0;
  font-size: 11px;
  color: var(--c-muted-2, #7d8e9d);
}
.rail-notes {
  margin: 0;
  padding-left: 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 12px;
  line-height: 1.65;
  color: var(--c-muted-2, #7d8e9d);
}
</style>
