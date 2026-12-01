import { test, expect } from '@playwright/test';
import { operations } from '../../src/api/schema';
import fixtures from '../fixtures/responses.json' with { type: 'json' };

test('真实模式各学习分区使用契约样例渲染且不回退演示', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path.endsWith('/events')) {
      await route.fulfill({ contentType: 'text/event-stream', body: ': connected\n\n' });
      return;
    }
    const entry = Object.entries(operations).find(
      ([, op]) =>
        op.method === request.method() &&
        new RegExp('^' + op.path.replace(/\{[^}]+\}/g, '[^/]+') + '$').test(path),
    );
    const data = entry && (fixtures as Record<string, unknown>)[entry[0]];
    await route.fulfill({
      status: data ? 200 : 404,
      json: {
        code: data ? 'OK' : 'RESOURCE_NOT_FOUND',
        message: data ? 'ok' : '暂无数据',
        data: data ?? null,
        traceId: 'layout-test',
      },
    });
  });
  await page.goto('/login');
  await page.evaluate(() => {
    sessionStorage.clear();
  });
  for (const path of [
    '/dashboard',
    '/schools',
    '/public-courses',
    '/professional-courses',
    '/qa',
    '/practice',
    '/planning',
    '/exams',
    '/interview',
    '/news',
    '/companion',
  ]) {
    await page.goto(path);
    await expect(page.locator('h1')).toBeVisible();
    await expect(page.getByRole('button', { name: /真实接口模式/ })).toBeVisible();
    await expect(page.locator('.demo-banner')).toHaveCount(0);
    // 正式择校保留完整筛选页，其余学习工作空间使用分区页签。
    if (path === '/schools') {
      await expect(page.getByRole('region', { name: '择校条件' })).toBeVisible();
    } else await expect(page.getByRole('tab').first()).toBeVisible();
    for (const tab of await page.getByRole('tab').all()) {
      await tab.click();
      await expect(tab).toHaveAttribute('aria-selected', 'true');
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1),
      ).toBe(true);
    }
  }
  expect(errors).toEqual([]);
});
