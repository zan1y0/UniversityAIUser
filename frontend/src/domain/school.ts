/**
 * 文件说明：择校页面纯逻辑，校验条件、构造请求并生成推荐与对比展示文案。
 */
import type {
  ComparisonInput,
  Program,
  ProgramFacts,
  ProgramRecommendation,
  RecommendationInput,
  SchoolOptions,
} from '../api/generated';

/**
 * 择校页的纯逻辑：条件校验、请求体构造与结果文案都放在这里，
 * 页面只负责绑定状态与渲染，便于单元测试覆盖真实规则。
 */
/**
 * 择校推荐档位编码，区分冲刺、稳妥、保底、高风险和待评估。
 */
export type Tier = ProgramRecommendation['tier'];
/**
 * 推荐证据质量编码，供缺失数据解释和展示。
 */
export type DataQuality = NonNullable<ProgramRecommendation['dataQuality']>;

export const TIER_ORDER: Tier[] = ['reach', 'match', 'safety', 'highRisk', 'pending'];

export const TIER_LABELS: Record<Tier, string> = {
  reach: '冲刺',
  match: '稳妥',
  safety: '相对保底',
  highRisk: '高风险',
  pending: '待评估',
};

export const TIER_TONES: Record<Tier, string> = {
  reach: 'orange',
  match: 'green',
  safety: 'purple',
  highRisk: 'red',
  pending: '',
};

/** 页面一次请求 10 条，与后端默认页大小无关，便于“加载更多”。 */
export const PAGE_SIZE = 10;
export const COMPARISON_LIMIT = 4;

/**
 * 择校页面筛选状态，保留输入文本、年份、地区及报考偏好。
 */
export interface SchoolFilters {
  undergraduateMajor: string;
  /** number 来自 type="number" 输入框的 v-model 自动转换，统一按文本解析。 */
  estimatedScore: string | number;
  difficulty: 'easy' | 'medium' | 'hard';
  year: number | null;
  regions: string[];
  targetMajor: string;
  studyMode: '' | '全日制' | '非全日制';
  mathExam: '' | 'any' | 'math1' | 'math2' | 'math3';
  scoreScale: '' | '300' | '500';
}

/**
 * 根据后端可选条件创建择校筛选初始值。
 *
 * @param options 请求、查询或浏览器能力配置
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function defaultFilters(options: SchoolOptions | null): SchoolFilters {
  return {
    undergraduateMajor: '',
    estimatedScore: '',
    difficulty: 'medium',
    year: options?.selectedYear ?? options?.years[0] ?? null,
    regions: [],
    targetMajor: '',
    studyMode: '',
    mathExam: '',
    scoreScale: '',
  };
}

/**
 * 请求构造结果，区分有效请求与用户可读校验错误。
 */
export type BuildResult = { ok: true; input: RecommendationInput } | { ok: false; message: string };

/**
 * 把表单状态转成契约里的 RecommendationInput。
 * 只有用户真的填了才会带可选字段，避免契约的 additionalProperties 校验
 * 与“未知条件被当成筛选条件”同时出问题。
 */
/**
 * 校验专业、成绩、年份和报考偏好，构造推荐请求或返回可展示错误。
 *
 * @param filters 择校筛选表单状态
 * @param page 分页页码或浏览器测试页面
 * @param pageSize 当前流程的 pageSize 输入
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function buildRecommendationInput(
  filters: SchoolFilters,
  page = 1,
  pageSize = PAGE_SIZE,
): BuildResult {
  const undergraduateMajor = filters.undergraduateMajor.trim();
  if (!undergraduateMajor) return { ok: false, message: '请先填写本科专业，推荐会据此估算跨专业成本。' };
  if (undergraduateMajor.length > 100)
    return { ok: false, message: '本科专业最多 100 个字符，请填写规范的专业名称。' };
  if (filters.year === null || !Number.isInteger(filters.year))
    return { ok: false, message: '请选择招生年份。' };

  const scoreScale = filters.scoreScale === '' ? undefined : (Number(filters.scoreScale) as 300 | 500);
  let estimatedScore: number | undefined;
  const rawScore = String(filters.estimatedScore ?? '').trim();
  if (rawScore !== '') {
    const parsed = Number(rawScore);
    if (!Number.isFinite(parsed) || parsed < 0)
      return { ok: false, message: '预估总分需要是不小于 0 的数字。' };
    const limit = scoreScale ?? 500;
    if (parsed > limit) return { ok: false, message: `预估总分不能超过 ${limit} 分。` };
    estimatedScore = Math.round(parsed);
  }

  const targetMajor = filters.targetMajor.trim();
  if (targetMajor.length > 100) return { ok: false, message: '目标专业最多 100 个字符。' };

  return {
    ok: true,
    input: {
      undergraduateMajor,
      year: filters.year,
      difficulty: filters.difficulty,
      page: Math.max(1, Math.trunc(page)),
      pageSize: Math.min(100, Math.max(1, Math.trunc(pageSize))),
      ...(estimatedScore === undefined ? {} : { estimatedScore }),
      ...(filters.regions.length ? { regions: filters.regions.slice(0, 34) } : {}),
      ...(targetMajor ? { targetMajor } : {}),
      ...(filters.studyMode ? { studyMode: filters.studyMode } : {}),
      ...(filters.mathExam && filters.mathExam !== 'any' ? { mathExam: filters.mathExam } : {}),
      ...(scoreScale === undefined ? {} : { scoreScale }),
    },
  };
}

/** 对比请求沿用同一组条件，保证“分析依据”和推荐列表一致。 */
/**
 * 校验已选专业数量与年份，构造专业对比请求。
 *
 * @param programIds 当前流程的 programIds 输入，类型为 string[]
 * @param input 已收集的页面输入或待校验请求
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function buildComparisonInput(programIds: string[], input: RecommendationInput): ComparisonInput {
  return {
    programIds,
    year: input.year,
    ...(input.undergraduateMajor ? { undergraduateMajor: input.undergraduateMajor } : {}),
    ...(input.estimatedScore === undefined ? {} : { estimatedScore: input.estimatedScore }),
    ...(input.difficulty ? { difficulty: input.difficulty } : {}),
    ...(input.scoreScale === undefined ? {} : { scoreScale: input.scoreScale }),
  };
}

/**
 * 把推荐匹配分转换为展示文本，保留未知状态。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function formatMatchScore(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '未计算';
  return `${Math.round(value)} / 100`;
}

/**
 * 展示个人成绩与历史参考线的分差及方向。
 *
 * @param gap 当前流程的 gap 输入，类型为 number | null | undefined
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function formatGap(gap: number | null | undefined): string {
  if (gap === null || gap === undefined || !Number.isFinite(gap)) return '暂无分差';
  if (Math.abs(gap) < 0.05) return '与参考线持平';
  return `${gap > 0 ? '高出' : '低于'} ${round1(Math.abs(gap))} 分`;
}

/**
 * 按有效数据和满分口径格式化成绩。
 *
 * @param value 待校验、转换或保存的当前值
 * @param unit 当前流程的 unit 输入
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function formatScore(value: number | null | undefined, unit = '分'): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '暂无数据';
  return `${round1(value)} ${unit}`;
}

/**
 * 格式化招生人数变化比例，缺失时显示未知。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function formatEnrollmentChange(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '暂无同口径数据';
  if (value === 0) return '与上一可比年份持平';
  return `比上一可比年份${value > 0 ? '增加' : '减少'} ${Math.abs(value)} 人`;
}

/**
 * 格式化历史波动指标，避免把缺失值当成零。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function formatVolatility(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '波动暂无数据';
  return `近三年波动 ${round1(value)} 分`;
}

/**
 * 把证据质量编码转换为中文解释。
 *
 * @param quality 当前流程的 quality 输入，类型为 DataQuality | null | undefined
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function dataQualityText(quality: DataQuality | null | undefined): string {
  return quality === 'sufficient' ? '资料较完整' : quality === 'limited' ? '资料有限' : '资料情况未知';
}

/**
 * 把冲稳保及待评估分类转换为中文标签。
 *
 * @param tier 当前流程的 tier 输入，类型为 Tier
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function tierLabel(tier: Tier): string {
  return TIER_LABELS[tier] ?? TIER_LABELS.pending;
}

/**
 * 为推荐风险分类选择展示色调。
 *
 * @param tier 当前流程的 tier 输入，类型为 Tier
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function tierTone(tier: Tier): string {
  return TIER_TONES[tier] ?? '';
}

/**
 * 某一推荐档位及对应候选数量。
 */
export interface TierCount {
  tier: Tier;
  label: string;
  count: number;
}

/**
 * 统计各推荐档位数量，生成结果分布概览。
 *
 * @param counts 当前流程的 counts 输入，类型为 { reach: number; match: number; safety: number; highRisk: number; pending: number } | undefined
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function tierSummary(
  counts: { reach: number; match: number; safety: number; highRisk: number; pending: number } | undefined,
): TierCount[] {
  if (!counts) return [];
  return TIER_ORDER.filter((tier) => counts[tier] > 0).map((tier) => ({
    tier,
    label: TIER_LABELS[tier],
    count: counts[tier],
  }));
}

/**
 * 组合当前专业缺失证据的说明，提醒用户哪些指标不可比较。
 *
 * @param fields 当前流程的 fields 输入，类型为 string[] | undefined
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function missingFieldText(fields: string[] | undefined): string {
  if (!fields || !fields.length) return '暂无缺项';
  return `缺少：${fields.map(missingFieldLabel).join('、')}`;
}

const MISSING_LABELS: Record<string, string> = {
  scoreLine: '当年复试线',
  historicalScores: '历年复试线',
  recentHistory: '近年可比记录',
  enrollment: '统考招生计划',
  admissionRatio: '报录比',
  examSubjects: '初试科目',
  studyMode: '学习方式',
  scoreScale: '总分制',
  sources: '可核验来源',
};

/**
 * 将缺失字段编码转换为可读指标名称。
 *
 * @param field 要更新或检查的字段名
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function missingFieldLabel(field: string): string {
  return MISSING_LABELS[field] ?? field;
}

/**
 * 提取并展示原始考试科目信息，不推断未知科目。
 *
 * @param subjects 当前流程的 subjects 输入，类型为 string | null | undefined
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function examSubjectText(subjects: string | null | undefined): string {
  return subjects && subjects.trim() ? subjects : '初试科目暂无数据';
}

/** 选择对比对象：返回新的 id 列表与需要提示的文案。 */
/**
 * 维护对比勾选集合，控制上限并避免重复专业。
 *
 * @param ids 当前流程的 ids 输入，类型为 string[]
 * @param id 当前操作定位的资源标识
 * @param limit 当前流程的 limit 输入
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function toggleComparison(
  ids: string[],
  id: string,
  limit = COMPARISON_LIMIT,
): { ids: string[]; message?: string } {
  if (ids.includes(id)) return { ids: ids.filter((item) => item !== id) };
  if (ids.length >= limit) return { ids, message: `最多同时对比 ${limit} 个专业` };
  return { ids: [...ids, id] };
}

/**
 * 从可比较年份中取得最新有效指标。
 *
 * @param facts 当前流程的 facts 输入，类型为 ProgramFacts
 * @param type 当前流程的 type 输入，类型为 ProgramFacts['metrics'][number]['type']
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function latestMetric(facts: ProgramFacts, type: ProgramFacts['metrics'][number]['type']): number | null {
  const values = facts.metrics
    .filter((metric) => metric.type === type && metric.value !== null)
    .sort((a, b) => b.year - a.year);
  return values.length ? values[0]!.value : null;
}

/**
 * 专业对比表行，组合指标名称和各专业的展示单元格。
 */
export interface ComparisonRow {
  key: string;
  label: string;
  values: string[];
}

/**
 * 对比表只使用后端返回的同口径字段：缺少分析或指标时明确写“暂无数据”，
 * 不把缺失值补成 0，也不据此推算录取概率。
 */
/**
 * 把多个专业的事实和缺失信息组织为对比表格行。
 *
 * @param programs 院校专业候选列表
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function comparisonRows(programs: ProgramFacts[]): ComparisonRow[] {
  /**
   * 构造单个对比单元格，保留数值、缺失和来源状态。
   *
   * @param facts 当前流程的 facts 输入，类型为 ProgramFacts
   * @param render 当前流程的 render 输入，类型为 (analysis: ProgramRecommendation) => string
   * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
   */
  const cell = (facts: ProgramFacts, render: (analysis: ProgramRecommendation) => string): string => {
    if (!facts.analysis) return '暂无分析';
    return render(facts.analysis);
  };
  const rows: ComparisonRow[] = [
    {
      key: 'tier',
      label: '目标梯度',
      values: programs.map((facts) => cell(facts, (analysis) => tierLabel(analysis.tier))),
    },
    {
      key: 'matchScore',
      label: '匹配度',
      values: programs.map((facts) => cell(facts, (analysis) => formatMatchScore(analysis.matchScore))),
    },
    {
      key: 'referenceScore',
      label: '参考复试线',
      values: programs.map((facts) => cell(facts, (analysis) => formatScore(analysis.referenceScore))),
    },
    {
      key: 'scoreGap',
      label: '与参考线差距',
      values: programs.map((facts) => cell(facts, (analysis) => formatGap(analysis.scoreGap))),
    },
    {
      key: 'volatility',
      label: '历史波动',
      values: programs.map((facts) => cell(facts, (analysis) => formatVolatility(analysis.scoreVolatility))),
    },
    {
      key: 'enrollmentChange',
      label: '同口径计划变化',
      values: programs.map((facts) =>
        cell(facts, (analysis) => formatEnrollmentChange(analysis.enrollmentChange)),
      ),
    },
    {
      key: 'examSubjects',
      label: '初试科目',
      values: programs.map((facts) => cell(facts, (analysis) => examSubjectText(analysis.examSubjects))),
    },
    {
      key: 'studyMode',
      label: '学习方式',
      values: programs.map((facts) => cell(facts, (analysis) => analysis.studyMode ?? '暂无数据')),
    },
    {
      key: 'scoreLine',
      label: '当年复试线',
      values: programs.map((facts) => formatScore(facts.program.scoreLine ?? latestMetric(facts, 'scoreLine'))),
    },
    {
      key: 'enrollment',
      label: '当年统考计划',
      values: programs.map((facts) =>
        formatScore(facts.program.enrollment ?? latestMetric(facts, 'enrollment'), '人'),
      ),
    },
    {
      key: 'admissionRatio',
      label: '报录比',
      values: programs.map((facts) => {
        const ratio = facts.program.admissionRatio ?? latestMetric(facts, 'admissionRatio');
        return ratio === null ? '暂无数据' : `1 : ${round1(ratio)}`;
      }),
    },
    {
      key: 'dataQuality',
      label: '资料完整度',
      values: programs.map((facts) => cell(facts, (analysis) => dataQualityText(analysis.dataQuality))),
    },
  ];
  return rows;
}

/**
 * 组合院校、专业及年份等候选标题。
 *
 * @param program 单个院校专业候选
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function programTitle(program: Program): string {
  return `${program.schoolName} · ${program.programName}`;
}

/**
 * 生成当前择校条件的简短摘要。
 *
 * @param programs 院校专业候选列表
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function selectionSummary(programs: Program[]): string {
  return programs.map(programTitle).join('；');
}

/**
 * 把有效数值四舍五入到一位小数。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function round1(value: number): number {
  return Math.round(value * 10) / 10;
}
