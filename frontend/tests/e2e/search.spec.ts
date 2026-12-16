import { expect, test, type Page } from '@playwright/test';
import fixtureData from '../fixtures/responses.json' with { type: 'json' };
import { operations } from '../../src/api/schema';
import type { BizType, SearchItem } from '../../src/api/global-search';

const school = 'a1000000-0000-4000-8000-000000000001';
const rows: SearchItem[] = [
  ['QUESTION', 'questions', '题目'],
  ['COURSE', 'subjects', '课程'],
  ['ARTICLE', 'notices', '文章'],
  ['SCHOOL', 'schools', '学校'],
  ['MAJOR', 'programs', '专业'],
].map(([type, source, label], index) => ({
  id: `${type}:${source}:${index}`,
  bizType: type as BizType,
  bizId: type === 'SCHOOL' ? school : `b1000000-0000-4000-8000-00000000000${index + 1}`,
  parentId: type === 'MAJOR' ? school : null,
  sourceTable: source! as SearchItem['sourceTable'],
  title: `人工智能${label}`,
  summary: `${label}的真实搜索摘要`,
  tags: [type!],
  highlight: {
    title: [`<mark>人工智能</mark>${label}`],
    summary: [`<mark>人工智能</mark>的学习资料`],
  },
}));
interface SearchInput {
  keyword: string;
  types?: BizType[];
  cursor?: string | null;
}
async function mockApi(
  page: Page,
  mode: 'results' | 'empty' | 'unavailable' | 'slow' | 'unsafe' = 'results',
) {
  const searches: SearchInput[] = [],
    details: URL[] = [];
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const envelope = (data: unknown) => ({
      code: 'OK',
      message: 'ok',
      traceId: 'search-e2e',
      data,
    });
    if (url.pathname === '/api/v1/auth/me') {
      await route.fulfill({
        json: envelope({
          id: '00000001-1111-4111-8111-111111111111',
          displayName: '搜索同学',
          activeRole: 'STUDENT',
          roles: ['STUDENT'],
          permissions: ['student:study:use'],
        }),
      });
      return;
    }
    if (url.pathname === '/api/v1/global-search/close') {
      await route.fulfill({ json: envelope({ closed: true }) });
      return;
    }
    if (url.pathname === '/api/v1/global-search') {
      const body = route.request().postDataJSON() as SearchInput;
      searches.push(body);
      if (mode === 'unavailable') {
        await route.fulfill({
          status: 503,
          json: {
            code: 'DEPENDENCY_UNAVAILABLE',
            message: '全文搜索暂不可用，请稍后重试',
            traceId: 'search-e2e',
            data: null,
          },
        });
        return;
      }
      if (mode === 'slow' && body.keyword === '旧词')
        await new Promise((resolve) => setTimeout(resolve, 1200));
      const result =
        mode === 'empty'
          ? []
          : body.types?.length
            ? rows.filter((item) => body.types!.includes(item.bizType))
            : rows;
      const items = body.cursor
        ? [
            {
              ...rows[2]!,
              id: 'extra-article',
              bizId: 'c1000000-0000-4000-8000-000000000001',
              title: '人工智能补充文章',
              highlight: {},
            },
          ]
        : result;
      await route
        .fulfill({
          json: envelope({
            items:
              mode === 'unsafe'
                ? items.map((item, index) =>
                    index === 0
                      ? {
                          ...item,
                          highlight: {
                            title: [
                              '<mark>人工智能</mark><img src=x onerror="window.searchXss=1">',
                            ],
                          },
                        }
                      : item,
                  )
                : items,
            total: mode === 'empty' ? 0 : body.types?.length ? items.length : 6,
            hasMore: mode !== 'empty' && !body.types?.length && !body.cursor,
            nextCursor:
              mode !== 'empty' && !body.types?.length && !body.cursor ? 'signed-cursor' : null,
          }),
        })
        .catch(() => {});
      return;
    }
    const match = rows.find(
      (item) =>
        url.pathname.endsWith(item.bizId) &&
        ((url.pathname.includes('/questions/') && item.bizType === 'QUESTION') ||
          (url.pathname.includes('/courses/') && item.bizType === 'COURSE') ||
          (url.pathname.includes('/notices/') && item.bizType === 'ARTICLE') ||
          (url.pathname.includes('/schools/programs/') && item.bizType === 'MAJOR') ||
          (url.pathname === `/api/v1/schools/${school}` && item.bizType === 'SCHOOL')),
    );
    if (match) {
      details.push(url);
      const names: Record<BizType, string> = {
        QUESTION: '数据库题目',
        COURSE: '数据库课程',
        ARTICLE: '数据库文章',
        SCHOOL: '数据库学校',
        MAJOR: '数据库专业',
      };
      const name = names[match.bizType];
      await route.fulfill({
        json: envelope({
          bizType: match.bizType,
          bizId: match.bizId,
          parentId: match.parentId,
          data: {
            id: match.bizId,
            ...(match.bizType === 'QUESTION'
              ? {
                  versionId: match.bizId,
                  subjectId: '00000003-1111-4111-8111-111111111111',
                  knowledgeId: '00000004-1111-4111-8111-111111111111',
                  kind: 'singleChoice',
                  difficulty: 'medium',
                  maxScore: 4,
                }
              : {}),
            title: name,
            name,
            stem: '真实题干',
            content: '数据库中的真实正文',
            schoolName: '数据库学校',
            programName: '数据库专业',
            major: '人工智能',
            year: 2026,
            options: [{ id: 'A', text: '选项' }],
            nodes: [{ id: 'node', name: '真实知识点' }],
            programs: [],
            sources: [],
          },
        }),
      });
      return;
    }
    if (url.pathname === '/api/v1/events') {
      await route.fulfill({ contentType: 'text/event-stream', body: ': connected\n\n' });
      return;
    }
    const entry = Object.entries(operations).find(
      ([, op]) => op.method === route.request().method() && op.path === url.pathname,
    );
    await route.fulfill({
      json: envelope(entry ? ((fixtureData as Record<string, unknown>)[entry[0]] ?? {}) : {}),
    });
  });
  return { searches, details };
}

test('搜索题目进入练习原题、刷新复用会话并可提交作答', async ({ page }) => {
  await mockApi(page);
  const selected = rows[0]!;
  const base = fixtureData.op043;
  const practice = {
    ...base,
    difficulty: 'medium',
    questions: [
      {
        ...base.questions[0]!,
        id: selected.bizId,
        versionId: selected.bizId,
        stem: '真实题干',
        difficulty: 'medium',
        options: [{ id: 'A', text: '选项' }],
      },
    ],
  };
  const creations: Record<string, unknown>[] = [],
    submissions: Record<string, unknown>[] = [];
  await page.route('**/api/v1/practice/sessions**', async (route) => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith('/attempts')) {
      submissions.push(route.request().postDataJSON());
      await route.fulfill({
        json: {
          code: 'OK',
          message: 'ok',
          traceId: 'practice-search',
          data: {
            ...fixtureData.op045,
            sessionId: practice.id,
            questionVersionId: selected.bizId,
          },
        },
      });
    } else {
      if (route.request().method() === 'POST') creations.push(route.request().postDataJSON());
      await route.fulfill({
        json: { code: 'OK', message: 'ok', traceId: 'practice-search', data: practice },
      });
    }
  });
  await page.goto('/search?q=人工智能');
  await page.getByRole('link', { name: '人工智能题目', exact: true }).click();
  await page.getByRole('link', { name: '进入刷题模块作答', exact: true }).click();
  await expect(page.locator('.question-stem')).toHaveText('真实题干');
  await expect(page).toHaveURL(new RegExp(`sessionId=${practice.id}`));
  expect(creations).toHaveLength(1);
  expect(creations[0]).toMatchObject({
    questionId: selected.bizId,
    subjectId: practice.subjectId,
    difficulty: 'medium',
  });
  await page.reload();
  await expect(page.locator('.question-stem')).toHaveText('真实题干');
  expect(creations).toHaveLength(1);
  await page.locator('.q-option').first().click();
  await page.getByRole('button', { name: '提交答案', exact: true }).click();
  await expect.poll(() => submissions.length).toBe(1);
  expect(submissions[0]).toMatchObject({
    questionVersionId: selected.bizId,
    answer: { optionId: 'A' },
  });
  await expect(page.getByRole('button', { name: '提交答案', exact: true })).toHaveCount(0);
});

test('搜索题目不可用时提示错误，不生成其他随机题目', async ({ page }) => {
  await mockApi(page);
  let creations = 0;
  await page.route('**/api/v1/practice/sessions', async (route) => {
    creations++;
    await route.abort();
  });
  await page.route('**/api/v1/practice/questions/*', async (route) =>
    route.fulfill({
      status: 404,
      json: {
        code: 'RESOURCE_NOT_FOUND',
        message: '题目已下架或无权访问',
        traceId: 'missing-question',
        data: null,
      },
    }),
  );
  await page.goto('/practice?questionId=' + rows[0]!.bizId);
  await expect(page.getByRole('alert')).toContainText('题目已下架或无权访问');
  expect(creations).toBe(0);
  await expect(page.locator('.question-stem')).toHaveCount(0);
});

test('导航栏全局搜索、高亮与游标加载更多，手机无溢出', async ({ page }, testInfo) => {
  const { searches } = await mockApi(page);
  await page.goto('/search');
  const nav = page.getByRole('search', { name: '全局搜索', exact: true });
  await nav.getByRole('searchbox').fill('人工智能');
  await nav.getByRole('button', { name: '搜索', exact: true }).click();
  await expect(page.locator('.global-search-result')).toHaveCount(5);
  await expect(page.locator('.global-search-result mark').first()).toHaveText('人工智能');
  await expect(page.getByText('共 6 条结果')).toBeVisible();
  await page.getByRole('button', { name: '加载更多', exact: true }).click();
  await expect(page.locator('.global-search-result')).toHaveCount(6);
  expect(searches[1]?.cursor).toBe('signed-cursor');
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await page.screenshot({
    path: testInfo.outputPath('global-search.png'),
    fullPage: true,
    animations: 'disabled',
  });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('五种分类向服务端发送正确业务类型', async ({ page }) => {
  const { searches } = await mockApi(page);
  await page.goto('/search?q=人工智能');
  await expect(page.locator('.global-search-result')).toHaveCount(5);
  for (const [type, label] of [
    ['QUESTION', '题目'],
    ['COURSE', '课程'],
    ['ARTICLE', '文章'],
    ['SCHOOL', '学校'],
    ['MAJOR', '专业'],
  ]) {
    await page.getByRole('tab', { name: label, exact: true }).click();
    await expect(page.locator('.global-search-result')).toHaveCount(1);
    await expect(page.getByRole('tab', { name: label, exact: true })).toHaveAttribute(
      'aria-selected',
      'true',
    );
    expect(searches.at(-1)?.types).toEqual([type]);
  }
});

test('五类结果进入真实详情 API，返回保留搜索结果', async ({ page }) => {
  const { details, searches } = await mockApi(page);
  await page.goto('/search?q=人工智能');
  const labels = ['题目', '课程', '文章', '学校', '专业'];
  for (const label of labels) {
    await expect(page.locator('.global-search-result')).toHaveCount(5);
    await page.getByRole('link', { name: `人工智能${label}`, exact: true }).click();
    await expect(page.getByRole('heading', { name: `数据库${label}`, exact: true })).toBeVisible();
    await page.getByRole('link', { name: '← 返回搜索结果' }).click();
  }
  expect(details).toHaveLength(5);
  expect(searches).toHaveLength(1);
  expect(details.at(-1)?.searchParams.get('parentId')).toBe(school);
});

test('空结果与服务错误分别展示', async ({ page }) => {
  await mockApi(page, 'empty');
  await page.goto('/search?q=不存在的资料');
  await expect(page.getByRole('heading', { name: '没有找到匹配结果' })).toBeVisible();
});

test('搜索服务异常提供明确错误与重试', async ({ page }) => {
  await mockApi(page, 'unavailable');
  await page.goto('/search?q=人工智能');
  await expect(page.getByRole('alert')).toContainText('全文搜索暂不可用');
  await expect(page.getByRole('button', { name: '重新搜索' })).toBeVisible();
  await expect(page.getByRole('heading', { name: '没有找到匹配结果' })).toHaveCount(0);
});

test('防抖取消旧请求，最终结果对应最新关键词', async ({ page }) => {
  const { searches } = await mockApi(page, 'slow');
  await page.goto('/search?q=旧词');
  const input = page.getByRole('search', { name: '全局搜索条件' }).getByRole('searchbox');
  await input.fill('人工智能');
  await expect(page).toHaveURL(/q=/);
  await expect(page.getByRole('heading', { name: '“人工智能”的搜索结果' })).toBeVisible();
  await expect(page.locator('.global-search-result')).toHaveCount(5);
  expect(searches.at(-1)?.keyword).toBe('人工智能');
});

test('高亮标签中的非 mark HTML 只作为文本显示', async ({ page }) => {
  await mockApi(page, 'unsafe');
  await page.goto('/search?q=人工智能');
  await expect(page.locator('.global-search-result')).toHaveCount(5);
  await expect(page.locator('.global-search-results img')).toHaveCount(0);
  await expect(page.locator('.global-search-result').first()).toContainText('<img src=x');
  expect(
    await page.evaluate(() => (window as Window & { searchXss?: number }).searchXss),
  ).toBeUndefined();
});
