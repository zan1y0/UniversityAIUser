import { test, expect, type Page } from '@playwright/test';
import { operations } from '../../src/api/schema';
import fixtureData from '../fixtures/responses.json' with { type: 'json' };
import type { Profile } from '../../src/api/generated';

const fixtures = fixtureData as unknown as Record<string, unknown>;
const school = 'a1000000-0000-4000-8000-000000000001';
const programs = [
  {
    ...fixtureData.op019.items[0],
    id: 'b1000000-0000-4000-8000-000000000001',
    schoolName: '上海交通大学',
    programName: '085410 人工智能 · 计算机学院',
    major: '人工智能',
    year: 2026,
  },
  {
    ...fixtureData.op019.items[0],
    id: 'b1000000-0000-4000-8000-000000000002',
    schoolName: '另一大学',
    programName: '083500 软件工程 · 信息学院',
    major: '软件工程',
    year: 2027,
  },
];
function state() {
  return {
    profile: { ...fixtureData.op004, targetProgramId: null } as Profile,
    fail: false,
    conflict: false,
    writes: [] as Record<string, unknown>[],
    queries: [] as URL[],
  };
}
type State = ReturnType<typeof state>;
async function mockApi(page: Page, server: State) {
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request(),
      url = new URL(request.url());
    const entry = Object.entries(operations).find(
      ([, op]) =>
        op.method === request.method() &&
        new RegExp('^' + op.path.replace(/\{[^}]+\}/g, '[^/]+') + '$').test(url.pathname),
    );
    const id = entry?.[0];
    let data: unknown = structuredClone(fixtures[id ?? ''] ?? {});
    if (url.pathname.endsWith('/auth/me'))
      data = {
        id: server.profile.user.id,
        displayName: '搜索测试同学',
        activeRole: 'STUDENT',
        roles: ['STUDENT'],
        permissions: ['student:study:use'],
      };
    if (url.pathname.endsWith('/session/csrf'))
      data = { token: 'test-token', headerName: 'X-CSRF-Token' };
    if (id === 'op004') data = server.profile;
    if (id === 'globalSearch')
      data = {
        items: programs.map((p) => ({
          id: 'MAJOR:programs:' + p.id,
          bizType: 'MAJOR',
          bizId: p.id,
          parentId: school,
          sourceTable: 'programs',
          title: `${p.schoolName} · ${p.programName}`,
          summary: `${p.year}年`,
          tags: [],
          highlight: {},
        })),
        total: 2,
        hasMore: false,
        nextCursor: null,
      };
    if (id === 'searchMajorDetail') {
      const program = programs.find((p) => url.pathname.endsWith(p.id))!;
      data = { bizType: 'MAJOR', bizId: program.id, parentId: school, data: program };
    }
    if (id === 'schoolOptions')
      data = {
        years: [2027, 2026],
        selectedYear: 2026,
        regions: [],
        majors: [],
        schools: programs.map((p) => p.schoolName),
        total: 2,
      };
    if (id === 'op019') {
      const items = programs.filter((p) => p.schoolName === url.searchParams.get('school'));
      data = { items, total: items.length, page: 1, pageSize: 20 };
    }
    if (id === 'op005') {
      const input = request.postDataJSON();
      server.writes.push(input);
      if (server.fail || server.conflict) {
        const conflict = server.conflict;
        if (conflict) {
          server.conflict = false;
          server.profile.version++;
          server.profile.dailyMinutes = 180;
        }
        await route.fulfill({
          status: conflict ? 409 : 503,
          json: {
            code: conflict ? 'VERSION_CONFLICT' : 'DEPENDENCY_UNAVAILABLE',
            message: conflict ? '资料已更新' : '保存失败',
            data: null,
            traceId: 'target-test',
          },
        });
        return;
      }
      server.profile = { ...server.profile, ...input, version: server.profile.version + 1 };
      data = server.profile;
    }
    if (id === 'op031') {
      server.queries.push(url);
      data = {
        items: [
          {
            id: '00000003-1111-4111-8111-111111111111',
            name: '计算机专业综合',
            discipline: 'computer',
            scope: 'discipline',
            curriculumVersion: 'shared-v1',
            bookIds: [],
            books: [],
          },
        ],
      };
    }
    if (id === 'op032')
      data = {
        subjectId: '00000003-1111-4111-8111-111111111111',
        examType: 'professional',
        year: 2026,
        edition: '测试版',
        sources: [],
        nodes: [
          {
            id: '00000004-1111-4111-8111-111111111111',
            subjectId: '00000003-1111-4111-8111-111111111111',
            parentId: null,
            name: '数据结构知识体系',
            depth: 0,
            order: 0,
          },
        ],
      };
    if (id === 'op034') data = { items: [], total: 0, page: 1, pageSize: 8 };
    await route.fulfill({ json: { code: 'OK', message: 'ok', traceId: 'target-test', data } });
  });
}
async function openResult(page: Page, index = 0) {
  await page.goto('/search?q=上海交通大学计算机&type=MAJOR');
  const program = programs[index]!;
  await page
    .getByRole('link', { name: `${program.schoolName} · ${program.programName}`, exact: true })
    .click();
  await expect(page.getByRole('heading', { name: program.programName, exact: true })).toBeVisible();
}

test('全文搜索进入专业详情，设为目标后主页显示且关联知识体系', async ({ page }) => {
  const server = state();
  await mockApi(page, server);
  await openResult(page);
  await page.getByRole('button', { name: '设为目标报考专业', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '已设为目标报考专业', exact: true }),
  ).toBeDisabled();
  expect(server.profile.targetProgramId).toBe(programs[0]!.id);
  await page.getByRole('link', { name: '查看个人主页 →', exact: true }).click();
  await expect(page.locator('.current-title')).toHaveText(programs[0]!.programName);
  await expect(page.locator('.current-main')).toContainText('上海交通大学');
  await expect(page.locator('.current-main')).toContainText('2026');
  await page.getByRole('link', { name: '查看专业课知识体系', exact: true }).click();
  // 课程默认收起，展开课程行后才会出现章节。
  await expect(page.locator('.course-name')).toHaveText('计算机专业综合');
  await page.locator('.course-head').click();
  await expect(page.locator('.node-name')).toHaveText('数据结构知识体系');
  expect(server.queries.at(-1)?.searchParams.get('discipline')).toBe('computer');
  expect(server.queries.at(-1)?.searchParams.has('programId')).toBe(false);
  expect(server.queries.at(-1)?.searchParams.has('year')).toBe(false);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('修改目标后全新浏览器会话恢复具体院校专业及年份', async ({ page, browser }) => {
  const server = state();
  server.profile.targetProgramId = programs[0]!.id;
  await mockApi(page, server);
  await openResult(page, 1);
  await page.getByRole('button', { name: '设为目标报考专业', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '已设为目标报考专业', exact: true }),
  ).toBeDisabled();
  expect(server.profile.targetProgramId).toBe(programs[1]!.id);
  const fresh = await browser.newPage();
  try {
    await mockApi(fresh, server);
    await fresh.goto('/professional-courses');
    await expect(fresh.locator('.scope-title')).toContainText(programs[1]!.programName);
    await expect(fresh.locator('.scope-main')).toContainText('另一大学');
    await fresh.locator('.course-head').click();
    await expect(fresh.locator('.node-name')).toHaveText('数据结构知识体系');
    expect(server.queries.at(-1)?.searchParams.has('year')).toBe(false);
    expect(server.queries.at(-1)?.searchParams.get('discipline')).toBe('computer');
    expect(server.queries.at(-1)?.searchParams.has('programId')).toBe(false);
  } finally {
    await fresh.close();
  }
});

test('数据库保存失败不替换旧目标，可重试', async ({ page }) => {
  const server = state();
  server.profile.targetProgramId = programs[1]!.id;
  server.fail = true;
  await mockApi(page, server);
  await openResult(page);
  await page.getByRole('button', { name: '设为目标报考专业', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText('保存失败');
  expect(server.profile.targetProgramId).toBe(programs[1]!.id);
  await expect(page.getByRole('button', { name: '设为目标报考专业', exact: true })).toBeEnabled();
  server.fail = false;
  await page.getByRole('button', { name: '设为目标报考专业', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '已设为目标报考专业', exact: true }),
  ).toBeDisabled();
});

test('并发版本冲突会重读资料，保留其他学习设置后保存', async ({ page }) => {
  const server = state();
  server.conflict = true;
  await mockApi(page, server);
  await openResult(page);
  await page.getByRole('button', { name: '设为目标报考专业', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '已设为目标报考专业', exact: true }),
  ).toBeDisabled();
  expect(server.writes).toHaveLength(2);
  expect(server.profile.dailyMinutes).toBe(180);
  expect(server.profile.targetProgramId).toBe(programs[0]!.id);
});
