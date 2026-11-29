<!-- 文件说明：院校专业检索、推荐与对比页面组件，组织页面展示及相关交互。 -->
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import AsyncState from '../components/AsyncState.vue';
import AppIcon from '../components/AppIcon.vue';
import SchoolSourceLinks from '../components/SchoolSourceLinks.vue';
import { backend } from '../api/backend';
import type {
  ComparisonInput,
  Program,
  ProgramComparison,
  ProgramRecommendations,
  SchoolOptions,
} from '../api/generated';
import { useLoad } from '../composables/useLoad';
import {
  COMPARISON_LIMIT,
  buildComparisonInput,
  buildRecommendationInput,
  comparisonRows,
  dataQualityText,
  defaultFilters,
  examSubjectText,
  formatEnrollmentChange,
  formatGap,
  formatMatchScore,
  formatScore,
  formatVolatility,
  missingFieldText,
  selectionSummary,
  tierLabel,
  tierSummary,
  tierTone,
  toggleComparison,
  type SchoolFilters,
} from '../domain/school';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const router = useRouter();
const {
  status: optionsStatus,
  error: optionsError,
  run: runOptions,
} = useLoad();
const { status, error, run } = useLoad();
const options = ref<SchoolOptions | null>(null);
const filters = reactive<SchoolFilters>(defaultFilters(null));
const results = ref<ProgramRecommendations | null>(null);
const queryError = ref('');
const page = ref(1);
const selectedPrograms = ref<Program[]>([]);
const comparison = ref<ProgramComparison | null>(null);
const compareError = ref('');
const comparing = ref(false);

const live = computed(() => app.mode === 'live');
const total = computed(() => results.value?.total ?? results.value?.items.length ?? 0);
const hasMore = computed(() => results.value !== null && results.value.items.length < total.value);
const counts = computed(() => tierSummary(results.value?.tierCounts));
const selectedIds = computed(() => selectedPrograms.value.map((program) => program.id));
const maxScore = computed(() => (filters.scoreScale === '300' ? 300 : 500));

/**
 * 加载择校可选年份、地区和专业条件，并校正当前表单。
 */
async function loadOptions() {
  if (!live.value) return;
  const result = await runOptions(() => backend.schoolOptions());
  if (!result) return;
  options.value = result;
  filters.year = result.selectedYear ?? result.years[0] ?? null;
}

onMounted(loadOptions);

/**
 * 切换地区筛选值，同时维护可选数量限制。
 *
 * @param region 当前流程的 region 输入，类型为 string
 */
function toggleRegion(region: string) {
  filters.regions = filters.regions.includes(region)
    ? filters.regions.filter((item) => item !== region)
    : [...filters.regions, region];
}

/**
 * 恢复择校筛选默认值并清理旧查询结果。
 */
function resetFilters() {
  filters.estimatedScore = '';
  filters.regions = [];
  filters.targetMajor = '';
  filters.studyMode = '';
  filters.mathExam = '';
  filters.scoreScale = '';
}

/**
 * 校验当前条件并开始新的院校专业检索，处理并发与旧响应失效。
 *
 * @param nextPage 当前流程的 nextPage 输入
 */
async function search(nextPage = 1) {
  if (!live.value) return;
  const built = buildRecommendationInput(filters, nextPage);
  if (!built.ok) {
    queryError.value = built.message;
    return;
  }
  queryError.value = '';
  if (nextPage === 1) {
    selectedPrograms.value = [];
    comparison.value = null;
    compareError.value = '';
    results.value = null;
  }
  page.value = nextPage;
  const result = await run(() => backend.recommendSchools(built.input));
  if (!result) return;
  results.value =
    nextPage === 1 || !results.value
      ? result
      : { ...result, items: [...results.value.items, ...result.items] };
  app.notify(`已找到 ${result.total ?? result.items.length} 个符合条件的招生专业`);
}

/**
 * 保持当前筛选条件加载下一页，并合并到已有推荐或搜索结果。
 */
function loadMore() {
  if (hasMore.value) void search(page.value + 1);
}

/**
 * 选择或取消一个专业参与对比，检查去重与数量上限。
 *
 * @param program 单个院校专业候选
 */
function toggleCompare(program: Program) {
  const outcome = toggleComparison(selectedIds.value, program.id);
  if (outcome.message) {
    app.notify(outcome.message);
    return;
  }
  selectedPrograms.value = outcome.ids.includes(program.id)
    ? [...selectedPrograms.value, program]
    : selectedPrograms.value.filter((item) => item.id !== program.id);
  comparison.value = null;
  compareError.value = '';
}

/**
 * 清空当前择校对比选择和对比结果。
 */
function clearComparison() {
  selectedPrograms.value = [];
  comparison.value = null;
  compareError.value = '';
}

/**
 * 提交已选专业进行指标对比，并展示缺失信息和来源证据。
 */
async function compare() {
  if (selectedPrograms.value.length < 2) {
    compareError.value = '请先选择 2-4 个专业，再开始对比。';
    return;
  }
  const built = buildRecommendationInput(filters, 1);
  if (!built.ok) {
    compareError.value = built.message;
    return;
  }
  const input: ComparisonInput = buildComparisonInput(selectedIds.value, built.input);
  compareError.value = '';
  comparing.value = true;
  try {
    comparison.value = await backend.compareSchools(input);
  } catch (cause) {
    comparison.value = null;
    compareError.value = cause instanceof Error ? cause.message : '对比失败，请稍后重试';
  } finally {
    comparing.value = false;
  }
}

/**
 * 从演示切换到真实模式，并加载可用后端条件与结果。
 */
function switchToLive() {
  app.setMode('live');
  void router.push('/login');
}
</script>

<template>
  <section v-if="!live" class="card">
    <div class="card-heading">
      <h2>择校需要真实招生数据</h2>
      <span class="tag">需要真实招生目录</span>
    </div>
    <p class="muted small">
      推荐、查询与对比都基于真实的院校专业目录、历年复试线和统考计划，因此需要在真实接口模式下登录后使用。
      演示模式不生成虚构院校，也不显示任何录取概率。
    </p>
    <div class="form-actions">
      <button class="btn" @click="switchToLive">
        <AppIcon name="arrow" :size="16" />切换到真实接口模式
      </button>
    </div>
  </section>

  <template v-else>
    <section class="card" aria-label="择校条件">
      <div class="card-heading">
        <h2>按你的情况筛选可报专业</h2>
        <span class="tag" v-if="options">
          {{ options.regions.length }} 个地区 · {{ options.majors.length }} 个专业 · 共
          {{ options.total }} 条目录
        </span>
      </div>
      <AsyncState
        v-if="optionsStatus !== 'success'"
        :status="optionsStatus"
        :error="optionsError"
        @retry="loadOptions"
      />
      <p v-else-if="!options || !options.years.length" class="notice">
        招生目录还没有可用年份。导入本年度院校专业目录后，这里会显示可推荐的专业。
      </p>
      <form v-else @submit.prevent="search(1)">
        <div class="form-grid">
          <label class="field">
            本科专业
            <input
              v-model="filters.undergraduateMajor"
              maxlength="100"
              aria-required="true"
              placeholder="例如：软件工程"
            />
          </label>
          <label class="field">
            预估总分（选填）
            <input
              v-model="filters.estimatedScore"
              type="number"
              min="0"
              :max="maxScore"
              inputmode="numeric"
              placeholder="不填只做专业匹配，不判断分差"
            />
          </label>
          <label class="field">
            目标梯度
            <select v-model="filters.difficulty">
              <option value="easy">求稳：优先分差充足</option>
              <option value="medium">均衡：兼顾分差与层次</option>
              <option value="hard">冲刺：优先更好的院校</option>
            </select>
          </label>
          <label class="field">
            招生年份
            <select v-model.number="filters.year">
              <option v-for="year in options.years" :key="year" :value="year">{{ year }} 年</option>
            </select>
          </label>
        </div>
        <details class="school-advanced">
          <summary>更多条件：目标专业、地区、学习方式、数学科目、总分制</summary>
          <div class="form-grid space-top">
            <label class="field">
              目标专业或代码
              <input v-model="filters.targetMajor" maxlength="100" placeholder="例如：计算机技术 或 085404" />
            </label>
            <label class="field">
              学习方式
              <select v-model="filters.studyMode">
                <option value="">不限</option>
                <option value="全日制">全日制</option>
                <option value="非全日制">非全日制</option>
              </select>
            </label>
            <label class="field">
              数学科目
              <select v-model="filters.mathExam">
                <option value="any">不限</option>
                <option value="math1">数学一</option>
                <option value="math2">数学二</option>
                <option value="math3">数学三</option>
              </select>
            </label>
            <label class="field">
              总分制
              <select v-model="filters.scoreScale">
                <option value="">按目录标注</option>
                <option value="500">500 分制</option>
                <option value="300">300 分制（管综等）</option>
              </select>
            </label>
          </div>
          <div class="field space-top">
            <span>意向地区（可多选，不选表示不限）</span>
            <div class="chips">
              <button
                v-for="region in options.regions"
                :key="region"
                type="button"
                class="chip"
                :class="{ active: filters.regions.includes(region) }"
                :aria-pressed="filters.regions.includes(region)"
                @click="toggleRegion(region)"
              >
                {{ region }}
              </button>
            </div>
          </div>
        </details>
        <div class="form-actions">
          <button class="btn" :disabled="status === 'loading'">
            <AppIcon name="search" :size="16" />查看推荐
          </button>
          <button
            v-if="filters.estimatedScore || filters.regions.length || filters.targetMajor || filters.studyMode || filters.mathExam || filters.scoreScale"
            type="button"
            class="text-btn"
            @click="resetFilters"
          >
            清空附加条件
          </button>
          <span class="muted small">
            排序依据：本科专业匹配、分数差距、历史资料完整度与波动；不提供录取概率。
          </span>
        </div>
        <p v-if="queryError" class="inline-error" role="alert">{{ queryError }}</p>
      </form>
    </section>

    <AsyncState
      v-if="status === 'loading' || status === 'error'"
      :status="status"
      :error="error"
      @retry="search(page)"
    />
    <p v-else-if="results && !results.items.length" class="state-box">
      没有符合这些条件的招生专业。可以放宽地区、目标专业或学习方式后再试。
    </p>

    <section v-if="results && results.items.length" aria-label="择校推荐结果">
      <div class="row between wrap section-gap">
        <h2>
          推荐结果 <span class="muted small">共 {{ total }} 个专业，已显示 {{ results.items.length }} 个</span>
        </h2>
        <div class="chips">
          <span v-for="item in counts" :key="item.tier" class="chip" :class="tierTone(item.tier)">
            {{ item.label }} {{ item.count }}
          </span>
        </div>
      </div>
      <p v-if="results.message" class="notice space-top">{{ results.message }}</p>
      <p class="muted small space-top">
        推荐说明解释的是“为什么适合你”和“还需要核实什么”，不是录取承诺。
      </p>
      <article v-for="item in results.items" :key="item.program.id" class="card space-top">
        <div class="row between wrap">
          <div>
            <h3>{{ item.program.schoolName }}</h3>
            <p class="muted small">
              {{ item.program.programName }} · {{ item.program.major }} · {{ item.program.region }} ·
              {{ item.program.year }} 年
            </p>
          </div>
          <div class="row">
            <span class="tag" :class="tierTone(item.tier)">{{ tierLabel(item.tier) }}</span>
            <span class="tag">匹配度 {{ formatMatchScore(item.matchScore) }}</span>
            <span class="tag" :class="item.dataQuality === 'limited' ? 'orange' : 'green'">
              {{ dataQualityText(item.dataQuality) }}
            </span>
          </div>
        </div>
        <div class="grid three space-top">
          <div>
            <p class="muted small">参考复试线</p>
            <p class="summary-value">{{ formatScore(item.referenceScore) }}</p>
            <p class="muted small">
              {{ item.scoreHistory.length }} 年可比记录 · {{ formatVolatility(item.scoreVolatility) }}
            </p>
          </div>
          <div>
            <p class="muted small">你的预估分与参考线</p>
            <p class="summary-value">{{ formatGap(item.scoreGap) }}</p>
            <p class="muted small">
              当年复试线 {{ formatScore(item.program.scoreLine) }} · 报录比
              {{ item.program.admissionRatio === null ? '暂无数据' : `1 : ${item.program.admissionRatio}` }}
            </p>
          </div>
          <div>
            <p class="muted small">招生计划</p>
            <p class="summary-value">{{ formatScore(item.program.enrollment, '人') }}</p>
            <p class="muted small">{{ formatEnrollmentChange(item.enrollmentChange) }}</p>
          </div>
        </div>
        <p class="muted small space-top">
          {{ examSubjectText(item.examSubjects) }} · {{ item.studyMode ?? '学习方式暂无数据' }} ·
          {{ item.degreeType ?? '学位类型暂无数据' }}
        </p>
        <ul v-if="item.reasons.length" class="school-reasons">
          <li v-for="reason in item.reasons" :key="reason">{{ reason }}</li>
        </ul>
        <details class="school-details">
          <summary>查看依据、风险与数据来源</summary>
          <div class="grid two space-top">
            <div>
              <p class="muted small">评分构成</p>
              <ul v-if="item.factors && item.factors.length" class="school-reasons">
                <li v-for="factor in item.factors" :key="factor.name">
                  {{ factor.name }}：{{ factor.score === null ? '未计算' : `${Math.round(factor.score)} 分` }}（权重
                  {{ Math.round(factor.weight * 100) }}%）
                </li>
              </ul>
              <p v-else class="muted small">补充预估分后才会给出匹配度评分。</p>
              <p class="muted small space-top">资料缺项：{{ missingFieldText(item.missingFields) }}</p>
            </div>
            <div>
              <p class="muted small">主要风险</p>
              <ul v-if="item.risks.length" class="school-risks">
                <li v-for="risk in item.risks" :key="risk">{{ risk }}</li>
              </ul>
              <p v-else class="muted small">未发现额外风险，仍需核对当年招生简章与专业目录。</p>
            </div>
          </div>
          <div class="grid two space-top">
            <div>
              <p class="muted small">历年复试线</p>
              <ul v-if="item.scoreHistory.length" class="school-history">
                <li v-for="sample in item.scoreHistory" :key="sample.year">
                  {{ sample.year }} 年 {{ sample.scoreLine }} 分 · <SchoolSourceLinks :sources="sample.sources" />
                </li>
              </ul>
              <p v-else class="muted small">暂无历年复试线。</p>
            </div>
            <div>
              <p class="muted small">专业目录来源</p>
              <SchoolSourceLinks :sources="item.program.sources" />
              <p v-if="item.enrollmentBasis" class="muted small space-top">
                计划口径：{{ item.enrollmentBasis }}
              </p>
            </div>
          </div>
        </details>
        <div class="form-actions">
          <button
            class="btn secondary"
            :class="{ light: selectedIds.includes(item.program.id) }"
            :aria-pressed="selectedIds.includes(item.program.id)"
            @click="toggleCompare(item.program)"
          >
            {{ selectedIds.includes(item.program.id) ? '已加入对比 · 点击移除' : '加入对比' }}
          </button>
          <span class="muted small">最多同时对比 {{ COMPARISON_LIMIT }} 个专业，已选 {{ selectedIds.length }} 个</span>
        </div>
      </article>
      <div v-if="hasMore" class="form-actions">
        <button class="btn light" :disabled="status === 'loading'" @click="loadMore">
          加载更多（已显示 {{ results.items.length }} / {{ total }}）
        </button>
      </div>
    </section>

    <section v-if="selectedPrograms.length" class="card section-gap" aria-label="择校对比结果">
      <div class="card-heading">
        <h2>专业对比</h2>
        <div class="row">
          <button class="text-btn" @click="clearComparison">清空</button>
          <button
            class="btn"
            :disabled="comparing || selectedPrograms.length < 2"
            @click="compare"
          >
            {{ comparing ? '对比中…' : `对比这 ${selectedPrograms.length} 个专业` }}
          </button>
        </div>
      </div>
      <p class="muted small">已选：{{ selectionSummary(selectedPrograms) }}</p>
      <p v-if="compareError" class="inline-error" role="alert">{{ compareError }}</p>
      <div v-if="comparing" class="state-box">正在按同一口径汇总复试线、科目与招生计划…</div>
      <div v-else-if="comparison" class="table-wrap space-top">
        <table>
          <thead>
            <tr>
              <th>指标</th>
              <th v-for="facts in comparison.programs" :key="facts.program.id">
                {{ facts.program.schoolName }}<br /><span class="muted small">{{ facts.program.programName }}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in comparisonRows(comparison.programs)" :key="row.key">
              <td>{{ row.label }}</td>
              <td v-for="(value, index) in row.values" :key="index">{{ value }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else-if="selectedPrograms.length < 2" class="muted small space-top">
        再选择至少 1 个专业即可开始对比。
      </p>
    </section>
  </template>
</template>

<style scoped>
.school-advanced {
  margin-top: 18px;
  border-top: 1px solid var(--line, #e6ece8);
  padding-top: 14px;
}
.school-advanced summary,
.school-details summary {
  cursor: pointer;
  font-size: 13px;
  color: #287a68;
}
.school-details {
  margin-top: 14px;
  border-top: 1px dashed var(--line, #e6ece8);
  padding-top: 12px;
}
.school-reasons,
.school-risks,
.school-history {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 12px;
  color: #4a5a52;
  line-height: 1.7;
}
.school-risks {
  color: #b15b5b;
}
.table-wrap table {
  min-width: 540px;
}
</style>
