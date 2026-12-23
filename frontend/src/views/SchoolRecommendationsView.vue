<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref } from 'vue';
import { execute } from '../api/contract';
import type { Profile, ProgramRecommendations, RecommendationInput } from '../api/generated';
import { useAppStore } from '../stores/app';
import SchoolSourceLinks from '../components/SchoolSourceLinks.vue';

const app = useAppStore();
const profile = ref<Profile>();
const loadingProfile = ref(true);
const profileError = ref('');
const year = ref(app.major?.year ?? new Date().getFullYear());
const years = ref<number[]>([]);
const score = ref<number | ''>('');
const regions = ref('');
const targetMajor = ref('');
const difficulty = ref<RecommendationInput['difficulty']>('medium');
const studyMode = ref<'' | NonNullable<RecommendationInput['studyMode']>>('');
const mathExam = ref<NonNullable<RecommendationInput['mathExam']>>('any');
const scoreScale = ref<300 | 500>(500);
const busy = ref(false);
const error = ref('');
const result = ref<ProgramRecommendations>();
const submitted = ref<RecommendationInput>();
const lifetime = new AbortController();
const ready = computed(() =>
  Boolean(
    profile.value?.undergraduateSchool?.trim() &&
    profile.value?.undergraduateMajor?.trim() &&
    profile.value.undergraduateMajor !== '尚未填写',
  ),
);
const tierLabels = {
  reach: '冲刺',
  match: '匹配',
  safety: '稳妥',
  highRisk: '高风险',
  pending: '待评估',
};
const tiers = ['reach', 'match', 'safety', 'highRisk', 'pending'] as const;
const pageSize = 20;

async function loadProfile() {
  loadingProfile.value = true;
  profileError.value = '';
  try {
    profile.value = await execute('op004', {}, { signal: lifetime.signal });
  } catch (err) {
    if (!lifetime.signal.aborted)
      profileError.value = err instanceof Error ? err.message : '本科资料读取失败';
  } finally {
    loadingProfile.value = false;
  }
}

async function loadOptions() {
  try {
    const options = await execute('schoolOptions', { query: {} }, { signal: lifetime.signal });
    years.value = options.years;
    if (!years.value.includes(year.value) && options.selectedYear != null)
      year.value = options.selectedYear;
  } catch {
    /* 仍允许直接填写招生年份。 */
  }
}

async function requestPage(body: RecommendationInput) {
  busy.value = true;
  error.value = '';
  try {
    result.value = await execute('op020', { body }, { signal: lifetime.signal });
    submitted.value = body;
  } catch (err) {
    if (!lifetime.signal.aborted)
      error.value = err instanceof Error ? err.message : '个性化推荐失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

async function recommend() {
  if (!ready.value || !profile.value || busy.value) return;
  if (
    !Number.isInteger(year.value) ||
    year.value < 2000 ||
    year.value > 2100 ||
    (score.value !== '' &&
      (!Number.isFinite(score.value) || score.value < 0 || score.value > scoreScale.value))
  ) {
    error.value = '请填写有效的招生年份和参考分数。';
    return;
  }
  const selectedRegions = [
    ...new Set(
      regions.value
        .split(/[、，,]/)
        .map((value) => value.trim())
        .filter(Boolean),
    ),
  ];
  const body: RecommendationInput = {
    undergraduateSchool: profile.value.undergraduateSchool,
    undergraduateMajor: profile.value.undergraduateMajor,
    year: year.value,
    difficulty: difficulty.value,
    scoreScale: scoreScale.value,
    mathExam: mathExam.value,
    page: 1,
    pageSize,
    ...(score.value !== '' ? { estimatedScore: score.value } : {}),
    ...(targetMajor.value.trim() ? { targetMajor: targetMajor.value.trim() } : {}),
    ...(selectedRegions.length ? { regions: selectedRegions } : {}),
    ...(studyMode.value ? { studyMode: studyMode.value } : {}),
  };
  result.value = undefined;
  await requestPage(body);
}

function goPage(page: number) {
  if (submitted.value && !busy.value) void requestPage({ ...submitted.value, page });
}

onMounted(() => {
  void loadProfile();
  void loadOptions();
});
onBeforeUnmount(() => lifetime.abort());
</script>

<template>
  <main class="recommendation-page">
    <nav class="school-navigation" aria-label="智能择校功能">
      <RouterLink class="btn secondary" to="/schools">院校智能筛选</RouterLink>
      <RouterLink class="btn" to="/schools/recommendations">个性化院校推荐</RouterLink>
    </nav>
    <div class="page-heading">
      <div>
        <h1>个性化院校推荐</h1>
        <p class="muted">结合本科专业、报考偏好和历史复试线，生成院校专业匹配建议。</p>
      </div>
    </div>
    <section class="card">
      <div class="card-heading">
        <h2>本科教育信息</h2>
        <RouterLink class="btn secondary" to="/profile">修改本科资料</RouterLink>
      </div>
      <p v-if="loadingProfile" role="status" class="muted">正在读取个人资料…</p>
      <p v-else-if="profileError" role="alert" class="inline-error">
        {{ profileError }} <button type="button" class="text-btn" @click="loadProfile">重试</button>
      </p>
      <div v-else class="profile-summary">
        <div>
          <span>本科院校</span><strong>{{ profile?.undergraduateSchool || '尚未填写' }}</strong>
        </div>
        <div>
          <span>本科专业</span><strong>{{ profile?.undergraduateMajor || '尚未填写' }}</strong>
        </div>
      </div>
      <p v-if="!ready && !loadingProfile && !profileError" class="muted">
        请先在个人主页保存本科院校和专业，再生成推荐。
      </p>
    </section>
    <section class="card section-gap">
      <div class="card-heading"><h2>报考偏好</h2></div>
      <form class="recommendation-form" @submit.prevent="recommend">
        <label class="field"
          ><span>招生年份</span
          ><select v-if="years.length" v-model.number="year">
            <option v-for="item in years" :key="item" :value="item">{{ item }}</option></select
          ><input v-else v-model.number="year" type="number" min="2000" max="2100" required
        /></label>
        <label class="field"
          ><span>目标专业（选填）</span
          ><input v-model="targetMajor" maxlength="100" placeholder="默认按本科专业匹配"
        /></label>
        <label class="field"
          ><span>意向地区（选填）</span><input v-model="regions" placeholder="如：四川、江苏"
        /></label>
        <label class="field"
          ><span>总分制</span
          ><select v-model.number="scoreScale">
            <option :value="500">500 分</option>
            <option :value="300">300 分</option>
          </select></label
        >
        <label class="field"
          ><span>预估初试分（选填）</span
          ><input
            v-model.number="score"
            type="number"
            min="0"
            :max="scoreScale"
            placeholder="填写后计算分数匹配度"
        /></label>
        <label class="field"
          ><span>择校偏好</span
          ><select v-model="difficulty">
            <option value="hard">冲刺优先</option>
            <option value="medium">匹配优先</option>
            <option value="easy">稳妥优先</option>
          </select></label
        >
        <label class="field"
          ><span>学习方式</span
          ><select v-model="studyMode">
            <option value="">不限</option>
            <option>全日制</option>
            <option>非全日制</option>
          </select></label
        >
        <label class="field"
          ><span>数学科目</span
          ><select v-model="mathExam">
            <option value="any">不限</option>
            <option value="math1">数学一</option>
            <option value="math2">数学二</option>
            <option value="math3">数学三</option>
          </select></label
        >
        <button class="btn recommend-button" :disabled="!ready || loadingProfile || busy">
          {{ busy ? '正在分析…' : '生成个性化推荐' }}
        </button>
      </form>
      <p v-if="error" class="inline-error" role="alert">{{ error }}</p>
    </section>
    <section v-if="result" class="section-gap result-section" aria-label="个性化推荐结果">
      <div class="card-heading">
        <h2>推荐结果</h2>
        <span class="muted">共 {{ result.total ?? result.items.length }} 个院校专业</span>
      </div>
      <p class="muted">{{ result.message }}</p>
      <div v-if="result.tierCounts" class="tier-counts">
        <div v-for="tier in tiers" :key="tier" class="card">
          <span>{{ tierLabels[tier] }}</span
          ><strong>{{ result.tierCounts[tier] }}</strong>
        </div>
      </div>
      <p v-if="!result.items.length" class="card muted">
        暂无符合条件的院校专业，请调整地区、专业或招生年份。
      </p>
      <article v-for="item in result.items" :key="item.program.id" class="card recommendation-card">
        <header>
          <div>
            <h3>{{ item.program.schoolName }}</h3>
            <p class="muted">
              {{ item.program.programName }} · {{ item.program.region }} ·
              {{ item.program.year }} 年
            </p>
          </div>
          <div class="match-score">
            <span class="tag">{{ tierLabels[item.tier] }}</span
            ><strong>{{ item.matchScore == null ? '待评估' : item.matchScore + ' 分' }}</strong
            ><small>综合匹配分</small>
          </div>
        </header>
        <div class="recommendation-metrics">
          <div>
            <span>历史参考线</span><strong>{{ item.referenceScore ?? '暂无' }}</strong>
          </div>
          <div>
            <span>预估分差</span
            ><strong>{{
              item.scoreGap == null ? '暂无' : (item.scoreGap >= 0 ? '+' : '') + item.scoreGap
            }}</strong>
          </div>
          <div>
            <span>历史波动</span><strong>{{ item.scoreVolatility ?? '暂无' }}</strong>
          </div>
          <div>
            <span>数据完整度</span
            ><strong>{{ item.dataQuality === 'sufficient' ? '较完整' : '有限' }}</strong>
          </div>
        </div>
        <div v-if="item.factors?.length" class="factor-grid">
          <div v-for="factor in item.factors" :key="factor.name">
            <span>{{ factor.name }} ({{ factor.weight }}%)</span
            ><progress v-if="factor.score != null" :value="factor.score" max="100"></progress
            ><small>{{ factor.score == null ? '暂无数据' : factor.score + ' / 100' }}</small>
          </div>
        </div>
        <h4>推荐理由</h4>
        <ul>
          <li v-for="reason in item.reasons" :key="reason">{{ reason }}</li>
        </ul>
        <h4 v-if="item.risks.length">风险与缺失数据</h4>
        <ul class="risk-list">
          <li v-for="risk in item.risks" :key="risk">{{ risk }}</li>
        </ul>
        <div v-if="item.scoreHistory.length" class="history">
          <b>历史复试线</b
          ><span v-for="sample in item.scoreHistory" :key="sample.year"
            >{{ sample.year }} 年：{{ sample.scoreLine }} 分</span
          >
        </div>
        <SchoolSourceLinks :sources="item.program.sources" />
      </article>
      <div v-if="(result.total ?? 0) > pageSize" class="pagination">
        <button
          class="btn secondary"
          :disabled="busy || (result.page ?? 1) <= 1"
          @click="goPage((result.page ?? 1) - 1)"
        >
          上一页</button
        ><span>第 {{ result.page ?? 1 }} 页</span
        ><button
          class="btn secondary"
          :disabled="busy || (result.page ?? 1) * pageSize >= (result.total ?? 0)"
          @click="goPage((result.page ?? 1) + 1)"
        >
          下一页
        </button>
      </div>
    </section>
  </main>
</template>

<style scoped>
.school-navigation {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.profile-summary,
.recommendation-metrics {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.profile-summary > div,
.recommendation-metrics > div {
  display: grid;
  gap: 5px;
  border: 1px solid var(--c-line);
  border-radius: 9px;
  padding: 12px;
  background: #fafafa;
}
.profile-summary span,
.recommendation-metrics span,
.match-score small {
  color: var(--c-muted);
  font-size: 12px;
}
.recommendation-form {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 13px;
}
.recommend-button {
  justify-self: start;
  align-self: end;
}
.tier-counts {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 9px;
  margin: 12px 0;
}
.tier-counts .card {
  display: grid;
  gap: 6px;
  text-align: center;
}
.tier-counts strong {
  font-size: 22px;
  color: var(--c-accent-dark);
}
.recommendation-card {
  margin-bottom: 12px;
}
.recommendation-card header {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: start;
}
.recommendation-card h3 {
  margin: 0;
  font-size: 17px;
}
.recommendation-card h4 {
  margin: 15px 0 5px;
}
.match-score {
  display: grid;
  text-align: right;
  gap: 5px;
  white-space: nowrap;
}
.match-score strong {
  font-size: 23px;
  color: var(--c-accent-dark);
}
.recommendation-metrics {
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin: 12px 0;
}
.factor-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.factor-grid > div {
  display: grid;
  gap: 4px;
}
.factor-grid progress {
  width: 100%;
  accent-color: var(--c-accent-dark);
}
.recommendation-card ul {
  padding-left: 20px;
  margin: 4px 0;
  line-height: 1.7;
}
.risk-list {
  color: #9a550c;
}
.history,
.pagination {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  align-items: center;
  margin-top: 12px;
}
.pagination {
  justify-content: center;
}
@media (max-width: 720px) {
  .recommendation-form,
  .factor-grid {
    grid-template-columns: 1fr;
  }
  .recommendation-metrics,
  .tier-counts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
