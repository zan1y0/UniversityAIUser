/**
 * 文件说明：择校推荐与对比端到端测试，验证相关交互和关键边界行为。
 */
import { test, expect, type Page } from '@playwright/test';
import type {
  Program,
  ProgramComparison,
  ProgramFacts,
  ProgramRecommendation,
  ProgramRecommendations,
  Source,
} from '../../src/api/generated';
import fixtures from '../fixtures/responses.json' with { type: 'json' };

const identity = {
  id: '44444444-4444-4444-8444-444444444444',
  email: 'student@example.test',
  displayName: '微光同学',
  activeRole: 'STUDENT',
  roles: ['STUDENT'],
  permissions: ['student:study:use'],
};

const source: Source = {
  title: '2026年东南大学各院系所复试分数线',
  url: 'https://yzb.seu.edu.cn/2026/0928/c6674a584558/page.htm',
  publisher: '东南大学研究生招生网',
  publishedAt: '2026-09-28T00:00:00Z',
  retrievedAt: '2026-11-01T02:00:00Z',
  version: '2026-09-28',
};

const programA: Program = {
  id: '11111111-1111-4111-8111-111111111111',
  schoolName: '东南大学',
  programName: '085404 计算机技术 · 009 计算机科学与工程学院',
  major: '计算机技术',
  region: '江苏',
  year: 2026,
  difficulty: 'medium',
  scoreLine: 344,
  enrollment: null,
  admissionRatio: null,
  sources: [source],
  snapshotId: '11111111-1111-4111-8111-111111111112',
};

const programB: Program = {
  id: '22222222-2222-4222-8222-222222222222',
  schoolName: '南京大学',
  programName: '085400 电子信息 · 021 计算机科学与技术系',
  major: '电子信息',
  region: '江苏',
  year: 2026,
  difficulty: 'medium',
  scoreLine: 352,
  enrollment: 40,
  admissionRatio: null,
  sources: [source],
  snapshotId: '22222222-2222-4222-8222-222222222223',
};

const recommendationA: ProgramRecommendation = {
  program: programA,
  matchScore: 72,
  reasons: [
    '本科软件工程与目标专业方向一致，跨专业准备成本较低。',
    '近三年可比复试线中位数 344 分，你的预估分高出 6 分。',
  ],
  risks: ['报录比缺失，无法推算录取概率，需要向院系核实。'],
  tier: 'match',
  studyMode: '全日制',
  examSubjects: '101 思想政治理论 / 201 英语（一） / 301 数学（一） / 408 计算机学科专业基础',
  degreeType: '专业学位',
  scoreScale: 500,
  referenceScore: 344,
  scoreGap: 6,
  scoreHistory: [
    {
      year: 2025,
      scoreLine: 338,
      sources: [source],
    },
    {
      year: 2026,
      scoreLine: 344,
      sources: [source],
    },
  ],
  scoreVolatility: 6,
  scoreChange: 6,
  enrollmentChange: null,
  enrollmentBasis: null,
  dataQuality: 'limited',
  factors: [
    { name: '专业匹配', score: 100, weight: 0.3 },
    { name: '分数与偏好', score: 78, weight: 0.4 },
    { name: '历史完整度', score: 70, weight: 0.2 },
    { name: '稳定度', score: 82, weight: 0.1 },
  ],
  missingFields: ['admissionRatio', 'enrollment'],
};

const recommendationB: ProgramRecommendation = {
  program: programB,
  matchScore: 58,
  reasons: ['目标专业与本科方向相关，但参考线比你的预估分高 2 分。'],
  risks: ['参考线来自单年记录，波动情况无法确认。'],
  tier: 'reach',
  studyMode: '全日制',
  examSubjects: '101 思想政治理论 / 201 英语（一） / 301 数学（一） / 408 计算机学科专业基础',
  degreeType: '专业学位',
  scoreScale: 500,
  referenceScore: 352,
  scoreGap: -2,
  scoreHistory: [{ year: 2026, scoreLine: 352, sources: [source] }],
  scoreVolatility: null,
  scoreChange: null,
  enrollmentChange: null,
  enrollmentBasis: null,
  dataQuality: 'limited',
  factors: [
    { name: '专业匹配', score: 100, weight: 0.3 },
    { name: '分数与偏好', score: 58, weight: 0.4 },
  ],
  missingFields: ['admissionRatio'],
};

const recommendations: ProgramRecommendations = {
  items: [recommendationA, recommendationB],
  page: 1,
  pageSize: 10,
  total: 2,
  year: 2027,
  message: '已按本科专业匹配、分数差距与历史资料完整度排序。',
  tierCounts: { reach: 1, match: 1, safety: 0, highRisk: 0, pending: 0 },
};

const factsA: ProgramFacts = {
  program: programA,
  metrics: [
    { type: 'scoreLine', year: 2026, value: 344, unit: 'points', sources: [source] },
    { type: 'enrollment', year: 2026, value: null, unit: 'persons', sources: [] },
  ],
  missingFields: ['admissionRatio', 'enrollment'],
  analysis: recommendationA,
};

const factsB: ProgramFacts = {
  program: programB,
  metrics: [
    { type: 'scoreLine', year: 2026, value: 352, unit: 'points', sources: [source] },
    { type: 'enrollment', year: 2026, value: 40, unit: 'persons', sources: [source] },
  ],
  missingFields: ['admissionRatio'],
  analysis: recommendationB,
};

const comparison: ProgramComparison = { year: 2027, programs: [factsA, factsB] };

/**
 * 择校端到端测试捕获的请求方法、路径及正文。
 */
interface Recorded {
  id: string;
  body?: Record<string, unknown>;
}

/**
 * 模拟院校检索、推荐和对比接口并记录请求参数。
 *
 * @param page 分页页码或浏览器测试页面
 * @param options 请求、查询或浏览器能力配置
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
async function mockSchools(
  page: Page,
  options: { emptyRecommendations?: boolean; failFirstRecommendation?: boolean } = {},
) {
  const recorded: Recorded[] = [];
  let failedOnce = false;
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    /**
     * 向被拦截的浏览器请求返回模拟接口响应。
     *
     * @param data 接口返回或待转换的业务数据
     */
    const fulfill = (data: unknown) =>
      route.fulfill({
        status: 200,
        json: { code: 'OK', message: 'ok', traceId: 'mock-school-decisions', data },
      });

    if (path.endsWith('/events')) {
      return route.fulfill({
        status: 200,
        headers: { 'content-type': 'text/event-stream' },
        body: 'event: ping\ndata: {}\n\n',
      });
    }
    if (path.endsWith('/session/csrf')) return fulfill(fixtures.op001);
    if (path.endsWith('/auth/me')) return fulfill(identity);
    if (path.endsWith('/notifications')) return fulfill(fixtures.op080);
    if (path.endsWith('/schools/options')) return fulfill(fixtures.schoolOptions);
    if (path.endsWith('/schools/recommendations')) {
      recorded.push({ id: 'op020', body: request.postDataJSON() as Record<string, unknown> });
      if (options.failFirstRecommendation && !failedOnce) {
        failedOnce = true;
        return route.fulfill({
          status: 500,
          json: {
            code: 'INTERNAL',
            message: '推荐服务暂时不可用',
            traceId: 'mock-school-decisions',
            data: null,
          },
        });
      }
      return fulfill(
        options.emptyRecommendations
          ? { items: [], total: 0, year: 2027, message: '该年份没有符合条件的招生专业。' }
          : recommendations,
      );
    }
    if (path.endsWith('/schools/comparisons')) {
      recorded.push({ id: 'op022', body: request.postDataJSON() as Record<string, unknown> });
      return fulfill(comparison);
    }
    return route.fulfill({
      status: 404,
      json: { code: 'NOT_FOUND', message: 'mock 未实现该接口', traceId: 'mock', data: null },
    });
  });
  return recorded;
}

/**
 * 在浏览器测试中切换真实接口模式，配合请求拦截验证页面行为。
 *
 * @param page 分页页码或浏览器测试页面
 */
async function useLiveMode(page: Page) {
  await page.addInitScript(() => window.sessionStorage.setItem('kaoyan-mode', 'live'));
}

test.describe('择校正式页', () => {
  test('按条件推荐、解释依据并对比所选专业', async ({ page }) => {
    await useLiveMode(page);
    const recorded = await mockSchools(page);
    await page.goto('/schools');

    const filters = page.getByRole('region', { name: '择校条件' });
    await expect(page.getByRole('heading', { name: '智能择校与专业分析' })).toBeVisible();
    await expect(filters.getByLabel('招生年份')).toHaveValue('2027');
    await filters.getByText('更多条件：目标专业、地区、学习方式、数学科目、总分制').click();
    await expect(filters.getByRole('button', { name: '江苏', exact: true })).toBeVisible();

    // 本科专业缺失时就地提示，不发出查询请求。
    await filters.getByRole('button', { name: '查看推荐' }).click();
    await expect(
      filters.getByText('请先填写本科专业，推荐会据此估算跨专业成本。'),
    ).toBeVisible();
    expect(recorded.filter((item) => item.id === 'op020')).toHaveLength(0);

    await filters.getByLabel('本科专业').fill('软件工程');
    await filters.getByLabel('预估总分（选填）').fill('350');
    await filters.getByRole('button', { name: '江苏', exact: true }).click();
    await filters.getByLabel('目标专业或代码').fill('085404');
    await filters.getByLabel('数学科目').selectOption('math2');
    await filters.getByRole('button', { name: '查看推荐' }).click();

    const results = page.getByRole('region', { name: '择校推荐结果' });
    await expect(results.getByRole('heading', { name: '东南大学' })).toBeVisible();

    expect(recorded.find((item) => item.id === 'op020')?.body).toEqual({
      undergraduateMajor: '软件工程',
      year: 2027,
      difficulty: 'medium',
      page: 1,
      pageSize: 10,
      estimatedScore: 350,
      regions: ['江苏'],
      targetMajor: '085404',
      mathExam: 'math2',
    });

    await expect(results.getByRole('heading', { name: '南京大学' })).toBeVisible();
    await expect(results.getByText('推荐结果')).toBeVisible();
    await expect(results.getByText('共 2 个专业，已显示 2 个')).toBeVisible();
    await expect(results.getByText('匹配度 72 / 100')).toBeVisible();
    await expect(results.getByText('冲刺 1')).toBeVisible();
    await expect(results.getByText('稳妥 1')).toBeVisible();
    await expect(results.getByText('高出 6 分', { exact: true })).toBeVisible();
    await expect(results.getByText('低于 2 分', { exact: true })).toBeVisible();
    await expect(results.getByText('资料有限')).toHaveCount(2);
    await expect(results.getByText('本科软件工程与目标专业方向一致，跨专业准备成本较低。')).toBeVisible();

    // 依据、风险与来源按需展开，展开后能看到具体来源链接。
    await results.getByText('查看依据、风险与数据来源').first().click();
    await expect(results.getByText('报录比缺失，无法推算录取概率，需要向院系核实。')).toBeVisible();
    await expect(results.getByText('资料缺项：缺少：报录比、统考招生计划')).toBeVisible();
    await expect(results.getByRole('link').first()).toBeVisible();

    // 选中两个专业后按同一口径对比。
    await results.getByRole('button', { name: '加入对比', exact: true }).first().click();
    await expect(results.getByRole('button', { name: '已加入对比 · 点击移除' })).toHaveCount(1);
    await results.getByRole('button', { name: '加入对比', exact: true }).first().click();
    await expect(results.getByRole('button', { name: '已加入对比 · 点击移除' })).toHaveCount(2);
    const compareSection = page.getByRole('region', { name: '择校对比结果' });
    await expect(compareSection).toBeVisible();
    await expect(compareSection.getByText('已选：东南大学 · 085404 计算机技术 · 009 计算机科学与工程学院；南京大学 · 085400 电子信息 · 021 计算机科学与技术系')).toBeVisible();
    await compareSection.getByRole('button', { name: '对比这 2 个专业' }).click();
    await expect(compareSection.getByRole('cell', { name: '与参考线差距' })).toBeVisible();

    expect(recorded.find((item) => item.id === 'op022')?.body).toEqual({
      programIds: [programA.id, programB.id],
      year: 2027,
      undergraduateMajor: '软件工程',
      estimatedScore: 350,
      difficulty: 'medium',
    });
    await expect(compareSection.getByRole('cell', { name: '高出 6 分' })).toBeVisible();
    await expect(compareSection.getByRole('cell', { name: '344 分' }).first()).toBeVisible();
    await expect(compareSection.getByRole('cell', { name: '352 分' }).first()).toBeVisible();
    await expect(compareSection.getByRole('cell', { name: '暂无数据' }).first()).toBeVisible();

    // 改条件重新查询时清空旧对比，避免展示过期结论。
    await filters.getByLabel('预估总分（选填）').fill('360');
    await filters.getByRole('button', { name: '查看推荐' }).click();
    await expect(compareSection).toHaveCount(0);
    await expect(results.getByRole('heading', { name: '东南大学' })).toBeVisible();
    await expect
      .poll(() => recorded.filter((item) => item.id === 'op020').at(-1)?.body?.estimatedScore)
      .toBe(360);

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(1);
  });

  test('演示模式说明数据来源，不请求择校接口', async ({ page }) => {
    const requested: string[] = [];
    page.on('request', (request) => {
      if (request.url().includes('/api/v1/')) requested.push(request.url());
    });
    await page.addInitScript(() => window.sessionStorage.setItem('kaoyan-mode', 'demo'));
    await page.goto('/schools');

    await expect(page.locator('h1', { hasText: '智能择校与专业分析' })).toBeVisible();
    await expect(page.getByText('切换到真实接口模式')).toBeVisible();
    await expect(page.getByText('演示模式不生成虚构院校，也不显示任何录取概率。')).toBeVisible();
    expect(requested.filter((url) => url.includes('/schools/'))).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(1);
  });

  test('没有结果时说明可以放宽哪些条件', async ({ page }) => {
    await useLiveMode(page);
    await mockSchools(page, { emptyRecommendations: true });
    await page.goto('/schools');

    const filters = page.getByRole('region', { name: '择校条件' });
    await filters.getByLabel('本科专业').fill('软件工程');
    await filters.getByRole('button', { name: '查看推荐' }).click();

    await expect(
      page.getByText('没有符合这些条件的招生专业。可以放宽地区、目标专业或学习方式后再试。'),
    ).toBeVisible();
    await expect(page.getByRole('region', { name: '择校推荐结果' })).toHaveCount(0);
  });

  test('接口失败时提示原因并可重试', async ({ page }) => {
    await useLiveMode(page);
    const recorded = await mockSchools(page, { failFirstRecommendation: true });
    await page.goto('/schools');

    const filters = page.getByRole('region', { name: '择校条件' });
    await filters.getByLabel('本科专业').fill('软件工程');
    await filters.getByRole('button', { name: '查看推荐' }).click();

    await expect(page.getByRole('alert').filter({ hasText: '推荐服务暂时不可用' })).toBeVisible();
    await page.getByRole('button', { name: '重新加载' }).click();

    await expect(page.getByRole('region', { name: '择校推荐结果' })).toBeVisible();
    await expect
      .poll(() => recorded.filter((item) => item.id === 'op020').length)
      .toBe(2);
  });
});
