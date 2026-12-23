import { test, expect, type Page } from '@playwright/test';
import { operations } from '../../src/api/schema';
import fixtureData from '../fixtures/responses.json' with { type: 'json' };
import fixtureJobs from '../fixtures/job-results.json' with { type: 'json' };
const fixtures = fixtureData as unknown as Record<string, Record<string, unknown>>;
const jobs = fixtureJobs as unknown as Record<string, unknown>;
const jobKinds: Record<string, string> = {
  op014: 'avatarInteraction',
  op023: 'schoolEvaluation',
  op026: 'explanation',
  op028: 'studyFeedback',
  op029: 'studyFeedback',
  op030: 'studyFeedback',
  op033: 'explanation',
  op035: 'explanation',
  op036: 'prediction',
  op038: 'recognition',
  op039: 'qa',
  op050: 'plan',
  op054: 'plan',
  op061: 'examScore',
  op064: 'scoreEstimate',
  op066: 'interviewTurn',
  op067: 'interviewReport',
  op069: 'introductionReview',
};
function findOperation(method: string, pathname: string) {
  return Object.entries(operations).find(
    ([, operation]) =>
      operation.method === method &&
      new RegExp('^' + operation.path.replace(/\{[^}]+\}/g, '([^/]+)') + '$').test(pathname),
  );
}
async function mockApi(page: Page) {
  let lastJob = 'plan';
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.pathname === '/api/v1/events') {
      await route.fulfill({ contentType: 'text/event-stream', body: ': connected\n\n' });
      return;
    }
    const entry = findOperation(request.method(), url.pathname);
    if (!entry) {
      await route.fulfill({
        status: 404,
        json: {
          code: 'RESOURCE_NOT_FOUND',
          message: '未约定的请求',
          data: null,
          traceId: 'mock-test',
          details: [],
        },
      });
      return;
    }
    const [id] = entry;
    let data: unknown;
    if (id === 'op009') data = jobs[lastJob];
    else data = structuredClone(fixtures[id] ?? {});
    if (id in jobKinds) lastJob = jobKinds[id];
    await route.fulfill({
      json: { code: 'OK', message: 'ok', traceId: 'mock-test', data },
    });
  });
}
const pages = [
  ['/dashboard', '学习工作台'],
  ['/planning', '个性化学习规划'],
  ['/schools', '智能择校与专业分析'],
  ['/public-courses', '公共课智能辅导'],
  ['/professional-courses', '专业课学习支持'],
  ['/qa', 'AI 答疑与解题'],
  ['/practice', '刷题与错题专项训练'],
  ['/wrong-book', '错题本复习'],
  ['/exams', '模考与估分系统'],
  ['/interview', '复试 AI 训练'],
  ['/news', '资讯与政策提醒'],
  ['/messages', '我的消息'],
  ['/companion', '数字人陪伴督学'],
] as const;
test.describe('主模块页面渲染', () => {
  for (const [path, title] of pages) {
    test(`${path} 使用真实契约数据渲染且无前端异常`, async ({ page }) => {
      const errors: string[] = [];
      page.on('pageerror', (error) => errors.push(error.message));
      await mockApi(page);
      await page.goto(path);
      await expect(page).toHaveURL(new RegExp(path.replace('/', '\\/') + '$'));
      await expect(page).toHaveTitle(`${title} · 研途 AI`);
      await expect(page.locator('#main, main, .page-view').first()).toBeVisible();
      expect(errors).toEqual([]);
    });
  }
});

test('政策通知长标题、多行摘要和来源链接不会重叠', async ({ page }) => {
  await mockApi(page);
  const source = {
    title: '政策公告',
    url: 'https://example.com/policy',
    publisher: '教育部',
    publishedAt: '2026-12-23T00:00:00Z',
    retrievedAt: '2026-12-23T00:00:00Z',
    version: '1',
  };
  const items = Array.from({ length: 6 }, (_, index) => ({
    id: `11111111-1111-4111-8111-${String(index).padStart(12, '0')}`,
    title: `第${index + 1}条：全国硕士研究生招生考试相关工作安排和考前注意事项的详细政策通知`,
    content: '考生应认真核对报名信息，关注报考点公告并按照相关要求准备材料。'.repeat(15),
    programId: null,
    region: null,
    year: 2027,
    category: 'policy',
    publishedAt: '2026-12-23T00:00:00Z',
    sources: [
      source,
      { ...source, publisher: '中国研究生招生信息网', url: 'https://example.com/notice' },
    ],
    version: 1,
  }));
  await page.route('**/api/v1/news/notices?*', (route) =>
    route.fulfill({
      json: {
        code: 'OK',
        message: 'ok',
        traceId: 'mock-test',
        data: { items, page: 1, pageSize: 20, total: items.length },
      },
    }),
  );
  await page.goto('/news');
  const rows = page.locator('.feed-row');
  await expect(rows).toHaveCount(items.length);
  const layout = await rows.evaluateAll((elements) =>
    elements.map((row) => {
      const bounds = row.getBoundingClientRect();
      const content = row.querySelector('.feed-body')!;
      const summary = row.querySelector('.feed-text')!.getBoundingClientRect();
      const sources = row.querySelector('.feed-sources')!.getBoundingClientRect();
      return {
        top: bounds.top,
        bottom: bounds.bottom,
        summaryBottom: summary.bottom,
        sourcesTop: sources.top,
        sourcesBottom: sources.bottom,
        overflows: content.scrollWidth > content.clientWidth + 1,
      };
    }),
  );
  for (const [index, row] of layout.entries()) {
    expect(row.summaryBottom).toBeLessThanOrEqual(row.sourcesTop + 1);
    expect(row.sourcesBottom).toBeLessThanOrEqual(row.bottom + 1);
    expect(row.overflows).toBe(false);
    if (index + 1 < layout.length)
      expect(row.bottom).toBeLessThanOrEqual(layout[index + 1].top + 1);
  }
  await rows.last().locator('.feed-sources a').first().scrollIntoViewIfNeeded();
  await expect(rows.last().locator('.feed-sources a').first()).toBeInViewport();
});
