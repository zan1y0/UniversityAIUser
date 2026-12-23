import { test, expect, type Page } from '@playwright/test';
import { operations } from '../../src/api/schema';
import fixtureJobs from '../fixtures/job-results.json' with { type: 'json' };
import fixtures from '../fixtures/responses.json' with { type: 'json' };

const program = {
  ...fixtures.op019.items[0],
  schoolName: '测试大学',
  programName: '085410 人工智能 · 计算机学院',
  major: '人工智能',
  year: 2026,
};

async function setup(page: Page, failSave = false, configured = false) {
  let profile = { ...fixtures.op004, targetProgramId: null as string | null };
  const queries: URL[] = [];
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const entry = Object.entries(operations).find(
      ([, op]) =>
        op.method === request.method() &&
        new RegExp('^' + op.path.replace(/\{[^}]+\}/g, '[^/]+') + '$').test(url.pathname),
    );
    const id = entry?.[0];
    let data: unknown = (fixtures as Record<string, unknown>)[id ?? ''] ?? {};
    if (url.pathname.endsWith('/auth/me'))
      data = {
        id: fixtures.op004.user.id,
        displayName: '测试同学',
        activeRole: 'STUDENT',
        roles: ['STUDENT'],
        permissions: ['student:study:use'],
      };
    if (url.pathname.endsWith('/session/csrf'))
      data = { token: 'test-token', headerName: 'X-CSRF-Token' };
    if (id === 'schoolOptions')
      data = {
        years: [2026],
        regions: [],
        majors: [],
        schools: ['测试大学', '另一大学'],
        total: 2,
        selectedYear: 2026,
      };
    if (id === 'op004') data = profile;
    if (id === 'op019') {
      queries.push(url);
      data = {
        items: [
          url.searchParams.get('school') === '另一大学'
            ? {
                ...program,
                id: '00000005-1111-4111-8111-111111111111',
                schoolName: '另一大学',
                programName: '未配置专业',
                major: '未配置专业',
              }
            : program,
        ],
        total: 1,
        page: 1,
        pageSize: 20,
      };
    }
    if (id === 'op005') {
      if (failSave) {
        await route.fulfill({
          status: 503,
          json: {
            code: 'DEPENDENCY_UNAVAILABLE',
            message: '保存失败',
            data: null,
            traceId: 'profile-test',
          },
        });
        return;
      }
      profile = { ...profile, ...request.postDataJSON(), version: profile.version + 1 };
      data = profile;
    }
    if (id === 'op020')
      data = {
        items: [
          {
            program,
            matchScore: 85,
            tier: 'match',
            studyMode: '全日制',
            referenceScore: 330,
            scoreGap: 20,
            scoreHistory: [],
            reasons: ['专业方向匹配'],
            risks: ['历史数据有限'],
          },
        ],
        page: 1,
        pageSize: 20,
        total: 1,
        year: 2026,
        tierCounts: { reach: 0, match: 1, safety: 0, highRisk: 0, pending: 0 },
        message: '推荐完成',
      };
    if (id === 'op021') data = { program, metrics: [], missingFields: [] };
    if (id === 'searchMajorDetail')
      data = { bizType: 'MAJOR', bizId: program.id, parentId: null, data: program };
    if (id === 'op031') {
      queries.push(url);
      data = {
        items: configured
          ? ['数据结构', '计算机网络'].map((name, index) => ({
              id: `0000000${index + 3}-1111-4111-8111-111111111111`,
              name,
              discipline: 'computer',
              programId: program.id,
              year: 2026,
              bookIds: [],
              books: [],
            }))
          : [],
      };
    }
    if (id === 'op032') {
      queries.push(url);
      const subjectId = url.searchParams.get('subjectId');
      data = {
        subjectId,
        examType: 'professional',
        year: 2026,
        edition: '测试版',
        sources: [],
        nodes: subjectId?.startsWith('00000003')
          ? [
              {
                id: '00000006-1111-4111-8111-111111111111',
                parentId: null,
                depth: 0,
                order: 0,
                subjectId,
                name: '线性表',
              },
              {
                id: '00000007-1111-4111-8111-111111111111',
                parentId: '00000006-1111-4111-8111-111111111111',
                depth: 1,
                order: 0,
                subjectId,
                name: '顺序表',
              },
            ]
          : [
              {
                id: '00000008-1111-4111-8111-111111111111',
                parentId: null,
                depth: 0,
                order: 0,
                subjectId,
                name: '网络协议',
              },
              {
                id: '00000009-1111-4111-8111-111111111111',
                parentId: '00000008-1111-4111-8111-111111111111',
                depth: 1,
                order: 0,
                subjectId,
                name: 'TCP 三次握手',
              },
            ],
      };
    }
    if (id === 'op034') data = { items: [], total: 0, page: 1, pageSize: 8 };
    if (id === 'op026') data = fixtures.op026;
    if (id === 'op009') {
      data = {
        ...fixtures.op009,
        kind: 'explanation',
        status: 'completed',
        progress: 100,
        result: fixtureJobs.explanation,
      };
    }
    await route.fulfill({ json: { code: 'OK', message: 'ok', traceId: 'profile-test', data } });
  });
  return queries;
}

test('先选学校再选专业，保存后展示并恢复，专业课只查询目标专业', async ({ page }) => {
  const queries = await setup(page);
  await page.goto('/profile');
  await expect(page.getByRole('combobox')).toHaveCount(0);
  await page.getByRole('option', { name: '测试大学', exact: true }).click();
  await page.getByRole('button', { name: '选择', exact: true }).click();
  await expect(page.locator('.current-title')).toHaveText(program.programName);
  expect(queries[0]?.searchParams.get('schoolExact')).toBe('true');
  await page.reload();
  await expect(page.locator('.current-title')).toHaveText(program.programName);
  await page.getByRole('link', { name: '查看专业课知识体系' }).click();
  await expect(page.getByText('该专业类别暂无共享知识体系')).toBeVisible();
  expect(queries.at(-1)?.searchParams.get('discipline')).toBe('computer');
  expect(queries.at(-1)?.searchParams.has('programId')).toBe(false);
  expect(queries.at(-1)?.searchParams.has('year')).toBe(false);
});

test('账号保存失败时保留原状态并允许重试', async ({ page }) => {
  await setup(page, true);
  await page.goto('/profile');
  await page.getByRole('option', { name: '测试大学', exact: true }).click();
  await page.getByRole('button', { name: '选择', exact: true }).click();
  await expect(page.getByText('报考专业未保存，请重新选择：保存失败')).toBeVisible();
  await expect(page.locator('.current-title')).toHaveText('还没有选择报考专业');
  await expect(page.getByRole('button', { name: '选择', exact: true })).toBeEnabled();
});

test('已配置专业默认收起课程，按章节查看知识体系', async ({ page }) => {
  await setup(page, false, true);
  await page.goto('/profile');
  await page.getByRole('option', { name: '测试大学', exact: true }).click();
  await page.getByRole('button', { name: '选择', exact: true }).click();
  await page.getByRole('link', { name: '查看专业课知识体系' }).click();
  // 同一页列出该专业的全部课程名，不提供课程切换下拉；课程默认收起。
  await expect(page.getByRole('combobox')).toHaveCount(0);
  await expect(page.locator('.course-name')).toHaveText(['数据结构', '计算机网络']);
  await expect(page.locator('.node-name')).toHaveCount(0);
  await expect(page.locator('.toggle-pill')).toHaveText(['1 章 ▼', '1 章 ▼']);
  // 点课程名展开章节，章节详情尚未出现。
  await page.locator('.course-head').first().click();
  await expect(page.locator('.node-name')).toHaveText(['线性表']);
  await expect(page.getByText('顺序表', { exact: true })).toHaveCount(0);
  await expect(page.locator('.reader-card')).toHaveCount(0);
  await expect(page.locator('.course-card').first().locator('.toggle-pill')).toHaveText([
    '收起章节 ▲',
  ]);
  // 点章节名，在下方阅读卡展示该章节的知识体系；不再展示真题板块。
  await page.locator('.course-card').first().locator('.node-head').click();
  await expect(page.locator('.reader-card')).toBeVisible();
  await expect(page.locator('.reader-card h2')).toHaveText('线性表');
  await expect(page.getByText('顺序表', { exact: true })).toBeVisible();
  await expect(page.getByText('TCP 三次握手', { exact: true })).toHaveCount(0);
  await expect(page.getByText('真题与讲解')).toHaveCount(0);
});

test('章节可以生成并展示分层讲解', async ({ page }) => {
  await setup(page, false, true);
  await page.goto('/profile');
  await page.getByRole('option', { name: '测试大学', exact: true }).click();
  await page.getByRole('button', { name: '选择', exact: true }).click();
  await page.getByRole('link', { name: '查看专业课知识体系' }).click();
  await page.locator('.course-head').first().click();
  await page.locator('.course-card').first().locator('.node-head').click();
  await page.getByRole('button', { name: '生成分层讲解', exact: true }).click();
  await expect(page.getByText('先明确条件。')).toBeVisible();
  await expect(page.getByText('识别题目条件')).toBeVisible();
});

test('切换学校后仅显示新学校专业，未支持门类不会冒充计算机课程', async ({ page }) => {
  const queries = await setup(page);
  await page.goto('/profile');
  await page.getByRole('option', { name: '测试大学', exact: true }).click();
  await expect(page.locator('.picker-program-name')).toContainText('人工智能');
  await page.getByRole('option', { name: '另一大学', exact: true }).click();
  await expect(page.locator('.picker-program-name')).toContainText('未配置专业');
  await expect(page.locator('.picker-program-name')).toHaveCount(1);
  await page.getByRole('button', { name: '选择', exact: true }).click();
  await expect(page.locator('.current-title')).toHaveText('未配置专业');
  await page.getByRole('link', { name: '查看专业课知识体系' }).click();
  await expect(page.getByText('该专业尚未匹配到知识体系类别')).toBeVisible();
  expect(queries.some((url) => url.pathname.endsWith('/professional-courses/subjects'))).toBe(
    false,
  );
});

test('本科资料保存后传入个性化推荐并展示匹配结果', async ({ page }) => {
  test.setTimeout(90_000);
  await setup(page);
  await page.goto('/profile');
  await page.getByLabel('本科院校').fill('成都测试大学');
  await page.getByLabel('本科专业').fill('软件工程');
  await page.getByRole('button', { name: '保存本科信息' }).click();
  await expect(page.getByText('本科资料已保存，可用于个性化院校推荐。')).toBeVisible();
  await page.goto('/schools');
  await page.getByRole('link', { name: '个性化院校推荐' }).click();
  await expect(page.getByText('成都测试大学', { exact: true })).toBeVisible();
  await expect(page.getByText('软件工程', { exact: true })).toBeVisible();
  await page.getByLabel('预估初试分（选填）').fill('350');
  const sent = page.waitForRequest(
    (request) => request.url().endsWith('/schools/recommendations') && request.method() === 'POST',
  );
  await page.getByRole('button', { name: '生成个性化推荐' }).click();
  const body = (await sent).postDataJSON();
  expect(body).toMatchObject({
    undergraduateSchool: '成都测试大学',
    undergraduateMajor: '软件工程',
    estimatedScore: 350,
  });
  await expect(page.getByText('85 分', { exact: true })).toBeVisible();
  await expect(page.getByText('专业方向匹配')).toBeVisible();
  await expect(page.getByText('历史数据有限')).toBeVisible();
});
