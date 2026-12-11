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
