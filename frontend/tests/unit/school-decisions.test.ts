/**
 * 文件说明：择校推荐与对比单元测试，验证相关交互和关键边界行为。
 */
import { describe, expect, it } from 'vitest';
import type { Program, ProgramFacts, ProgramRecommendation } from '../../src/api/generated';
import {
  buildComparisonInput,
  buildRecommendationInput,
  comparisonRows,
  dataQualityText,
  defaultFilters,
  formatEnrollmentChange,
  formatGap,
  formatMatchScore,
  formatVolatility,
  missingFieldText,
  tierLabel,
  tierSummary,
  tierTone,
  toggleComparison,
  type SchoolFilters,
} from '../../src/domain/school';

const base: SchoolFilters = {
  ...defaultFilters({ years: [2027, 2026], selectedYear: 2027, regions: ['江苏'], majors: [], total: 0 }),
  undergraduateMajor: '软件工程',
};

const program: Program = {
  id: '00000002-1111-4111-8111-111111111111',
  schoolName: '东南大学',
  programName: '085404 计算机技术 · 009 计算机科学与工程学院',
  major: '计算机技术',
  region: '江苏',
  year: 2026,
  difficulty: 'medium',
  scoreLine: 344,
  enrollment: 20,
  admissionRatio: null,
  sources: [],
  snapshotId: '11111111-1111-4111-8111-111111111111',
};

/**
 * 构造择校风险分析测试数据。
 *
 * @param overrides 当前流程的 overrides 输入，类型为 Partial<ProgramRecommendation>
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function analysis(overrides: Partial<ProgramRecommendation> = {}): ProgramRecommendation {
  return {
    program,
    matchScore: 72.4,
    tier: 'match',
    studyMode: '全日制',
    referenceScore: 344,
    scoreGap: 6,
    scoreVolatility: 12,
    scoreChange: 4,
    enrollmentChange: -10,
    dataQuality: 'sufficient',
    scoreHistory: [{ year: 2026, scoreLine: 344, sources: [] }],
    examSubjects: '101 思想政治理论 / 201 英语一 / 301 数学一 / 408 计算机学科专业基础',
    factors: [{ name: '专业匹配', score: 100, weight: 0.3 }],
    missingFields: ['admissionRatio'],
    reasons: ['本科专业与目标方向一致'],
    risks: ['报录比缺失，无法推算录取概率'],
    ...overrides,
  };
}

/**
 * 构造专业事实和来源证据测试数据。
 *
 * @param overrides 当前流程的 overrides 输入，类型为 Partial<ProgramFacts>
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function facts(overrides: Partial<ProgramFacts> = {}): ProgramFacts {
  return {
    program,
    metrics: [
      { type: 'scoreLine', year: 2026, value: 344, unit: 'points', sources: [] },
      { type: 'scoreLine', year: 2025, value: 338, unit: 'points', sources: [] },
      { type: 'enrollment', year: 2026, value: 20, unit: 'persons', sources: [] },
      { type: 'admissionRatio', year: 2026, value: null, unit: 'ratio', sources: [] },
    ],
    missingFields: ['admissionRatio'],
    analysis: analysis(),
    ...overrides,
  };
}

describe('择校条件转请求体', () => {
  it('必填项缺失时直接给出中文提示，不发出请求', () => {
    expect(buildRecommendationInput({ ...base, undergraduateMajor: '   ' })).toEqual({
      ok: false,
      message: '请先填写本科专业，推荐会据此估算跨专业成本。',
    });
    expect(buildRecommendationInput({ ...base, year: null }).ok).toBe(false);
  });

  it('只提交真正填写的可选条件，未填写不进入请求体', () => {
    const result = buildRecommendationInput(base);
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.input).toEqual({
      undergraduateMajor: '软件工程',
      year: 2027,
      difficulty: 'medium',
      page: 1,
      pageSize: 10,
    });
    expect(result.input).not.toHaveProperty('estimatedScore');
    expect(result.input).not.toHaveProperty('regions');
    expect(result.input).not.toHaveProperty('targetMajor');
    expect(result.input).not.toHaveProperty('studyMode');
    expect(result.input).not.toHaveProperty('mathExam');
    expect(result.input).not.toHaveProperty('scoreScale');
  });

  it('保留地区、目标专业、学习方式、数学与总分制，并裁掉“不限”数学', () => {
    const result = buildRecommendationInput({
      ...base,
      estimatedScore: '350.6',
      regions: ['江苏', '上海'],
      targetMajor: ' 085404 ',
      studyMode: '全日制',
      mathExam: 'any',
      scoreScale: '500',
    });
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.input).toEqual({
      undergraduateMajor: '软件工程',
      year: 2027,
      difficulty: 'medium',
      page: 1,
      pageSize: 10,
      estimatedScore: 351,
      regions: ['江苏', '上海'],
      targetMajor: '085404',
      studyMode: '全日制',
      scoreScale: 500,
    });
  });

  it('预估分来自 number 输入框时按数字解析，不会因 trim 报错', () => {
    const result = buildRecommendationInput({ ...base, estimatedScore: 350 });
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.input.estimatedScore).toBe(350);
    expect(buildRecommendationInput({ ...base, estimatedScore: 0 })).toEqual({
      ok: true,
      input: expect.objectContaining({ estimatedScore: 0 }),
    });
  });

  it('按总分制校验预估分，300 分制下 350 分不被接受', () => {
    const tooHigh = buildRecommendationInput({
      ...base,
      estimatedScore: '350',
      scoreScale: '300',
    });
    expect(tooHigh).toEqual({ ok: false, message: '预估总分不能超过 300 分。' });
    const negative = buildRecommendationInput({ ...base, estimatedScore: '-1' });
    expect(negative.ok).toBe(false);
  });

  it('对比请求沿用推荐条件但不带分页与地区', () => {
    const built = buildRecommendationInput({ ...base, estimatedScore: '350', scoreScale: '500' });
    if (!built.ok) throw new Error('unexpected');
    const comparison = buildComparisonInput(['a', 'b'], built.input);
    expect(comparison).toEqual({
      programIds: ['a', 'b'],
      year: 2027,
      undergraduateMajor: '软件工程',
      estimatedScore: 350,
      difficulty: 'medium',
      scoreScale: 500,
    });
  });
});

describe('择校结果文案', () => {
  it('匹配度、分差与计划变化都说明口径，不把缺失值写成 0', () => {
    expect(formatMatchScore(72.4)).toBe('72 / 100');
    expect(formatMatchScore(null)).toBe('未计算');
    expect(formatGap(6)).toBe('高出 6 分');
    expect(formatGap(-4.5)).toBe('低于 4.5 分');
    expect(formatGap(0)).toBe('与参考线持平');
    expect(formatGap(null)).toBe('暂无分差');
    expect(formatVolatility(12)).toBe('近三年波动 12 分');
    expect(formatVolatility(null)).toBe('波动暂无数据');
    expect(formatEnrollmentChange(-10)).toBe('比上一可比年份减少 10 人');
    expect(formatEnrollmentChange(0)).toBe('与上一可比年份持平');
    expect(formatEnrollmentChange(null)).toBe('暂无同口径数据');
    expect(dataQualityText('sufficient')).toBe('资料较完整');
    expect(dataQualityText('limited')).toBe('资料有限');
    expect(dataQualityText(undefined)).toBe('资料情况未知');
  });

  it('档位文案与统计只列出真实存在的档位', () => {
    expect(tierLabel('safety')).toBe('相对保底');
    expect(tierTone('highRisk')).toBe('red');
    expect(tierSummary(undefined)).toEqual([]);
    expect(
      tierSummary({ reach: 2, match: 0, safety: 3, highRisk: 1, pending: 0 }).map((item) => item.label),
    ).toEqual(['冲刺', '相对保底', '高风险']);
  });

  it('缺项字段翻译成中文说明', () => {
    expect(missingFieldText([])).toBe('暂无缺项');
    expect(missingFieldText(['admissionRatio', 'scoreLine'])).toBe('缺少：报录比、当年复试线');
  });
});

describe('对比选择与对比表', () => {
  it('最多选择 4 个专业，重复点击则移除', () => {
    let ids = toggleComparison([], 'a').ids;
    ids = toggleComparison(ids, 'b').ids;
    ids = toggleComparison(ids, 'c').ids;
    ids = toggleComparison(ids, 'd').ids;
    const overflow = toggleComparison(ids, 'e');
    expect(ids).toHaveLength(4);
    expect(overflow).toMatchObject({ ids, message: '最多同时对比 4 个专业' });
    expect(toggleComparison(ids, 'b').ids).toEqual(['a', 'c', 'd']);
  });

  it('对比表逐行给出同口径数值，缺少分析时明确标注', () => {
    const rows = comparisonRows([facts(), facts({ program: { ...program, id: 'x', scoreLine: null }, analysis: undefined })]);
    /**
     * 构造带明确字段和缺失值的测试专业记录。
     *
     * @param key 字段名或浏览器存储键
     */
    const row = (key: string) => rows.find((item) => item.key === key)!;
    expect(row('tier').values).toEqual(['稳妥', '暂无分析']);
    expect(row('referenceScore').values).toEqual(['344 分', '暂无分析']);
    expect(row('scoreGap').values).toEqual(['高出 6 分', '暂无分析']);
    expect(row('enrollmentChange').values).toEqual(['比上一可比年份减少 10 人', '暂无分析']);
    expect(row('admissionRatio').values).toEqual(['暂无数据', '暂无数据']);
    // 当年字段缺失时用指标里的同口径记录兜底，仍然不补 0。
    expect(row('scoreLine').values).toEqual(['344 分', '344 分']);
    expect(row('enrollment').values).toEqual(['20 人', '20 人']);
  });

  it('对比表按年份取最近一条有效指标，忽略空值', () => {
    const rows = comparisonRows([
      facts({
        program: { ...program, scoreLine: null, enrollment: null },
        metrics: [
          { type: 'scoreLine', year: 2024, value: 330, unit: 'points', sources: [] },
          { type: 'scoreLine', year: 2026, value: null, unit: 'points', sources: [] },
          { type: 'scoreLine', year: 2025, value: 336, unit: 'points', sources: [] },
          { type: 'admissionRatio', year: 2026, value: 2.5, unit: 'ratio', sources: [] },
        ],
      }),
    ]);
    expect(rows.find((item) => item.key === 'scoreLine')!.values).toEqual(['336 分']);
    expect(rows.find((item) => item.key === 'enrollment')!.values).toEqual(['暂无数据']);
    expect(rows.find((item) => item.key === 'admissionRatio')!.values).toEqual(['1 : 2.5']);
  });
});
