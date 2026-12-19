import { test, expect, type Page, type Route } from '@playwright/test';

const student = '11111111-1111-4111-8111-111111111111';
const teacher = '22222222-2222-4222-8222-222222222222';
const classroomId = '44444444-4444-4444-8444-444444444444';
const taskId = '33333333-3333-4333-8333-333333333333';

const teacherUser = {
  id: teacher,
  loginName: 'teacher',
  displayName: '指导老师',
  activeRole: 'TEACHER',
  roles: ['TEACHER'],
  permissions: [
    'teacher:student:list',
    'teacher:analytics:read',
    'teacher:task:read',
    'teacher:task:create',
    'teacher:task:cancel',
    'teacher:task:grade',
    'teacher:class:manage',
  ],
};

const studentUser = {
  id: student,
  loginName: 'student',
  displayName: '学习同学',
  activeRole: 'STUDENT',
  roles: ['STUDENT'],
  permissions: [
    'student:study:use',
    'student:teacher:manage',
    'student:task:read',
    'student:task:complete',
    'student:task:submit',
    'student:class:manage',
  ],
};

const summary = {
  studentId: student,
  statistics: {
    from: '2026-11-29',
    to: '2026-12-05',
    timezone: 'Asia/Shanghai',
    studyMinutes: 320,
    focus: null,
    correctRate: 0.75,
    attemptCount: 40,
    curve: [],
    algorithmVersion: 'interval-union-self-report-v1',
  },
  planTaskCount: 6,
  completedPlanTaskCount: 4,
  examScores: [{ id: 'exam-1', totalScore: 128 }],
};

const homework = (patch: Record<string, unknown> = {}): Record<string, any> => ({
  id: taskId,
  teacherId: teacher,
  studentId: student,
  title: '英语专项练习',
  description: '整理阅读错题',
  deadline: new Date(Date.now() + 86400000).toISOString(),
  status: 'pending',
  version: 1,
  createdAt: new Date().toISOString(),
  completedAt: null,
  classId: null,
  requiresSubmission: false,
  submission: null,
  ...patch,
});

type Reply = { status: number; json: unknown };
const ok = (data: unknown, status = 200): Reply => ({
  status,
  json: { code: 'OK', message: '操作成功', data, traceId: 'test' },
});
const unauthorized: Reply = {
  status: 401,
  json: { code: 'UNAUTHENTICATED', message: '请登录', data: null, traceId: 'test' },
};

async function answerApi(
  page: Page,
  handler: (path: string, method: string, body: () => any) => Reply | undefined,
) {
  await page.route('**/api/v1/**', async (route: Route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path.endsWith('/events')) {
      await route.fulfill({ contentType: 'text/event-stream', body: ': connected\n\n' });
      return;
    }
    const reply = await handler(path, request.method(), () => request.postDataJSON());
    if (!reply) {
      await route.fulfill({
        status: 404,
        json: { code: 'RESOURCE_NOT_FOUND', message: '暂无数据', data: null, traceId: 'test' },
      });
      return;
    }
    await route.fulfill(reply);
  });
}

async function login(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('邮箱', { exact: true }).fill(email);
  await page.getByLabel('密码', { exact: true }).fill('Test2026!');
  await page.locator('form button[type="submit"]').click();
}

test('老师可以创建班级，并按班级发布任务', async ({ page }) => {
  let authenticated = false;
  const classes: Record<string, unknown>[] = [
    {
      id: classroomId,
      name: '考研英语班',
      code: 'ABC123',
      teacherName: '指导老师',
      memberCount: 1,
    },
  ];
  const tasks: Record<string, unknown>[] = [];
  let publishBody: Record<string, any> | null = null;

  await answerApi(page, (path, method, body) => {
    if (path.endsWith('/session/csrf'))
      return ok({ token: 'test-csrf', headerName: 'X-CSRF-Token' });
    if (path.endsWith('/auth/me') && !authenticated) return unauthorized;
    if (path.endsWith('/auth/login') || path.endsWith('/auth/me')) {
      authenticated = true;
      return ok(teacherUser);
    }
    if (path.endsWith('/teacher/students'))
      return ok({ items: [{ id: student, displayName: '学习同学', loginName: 'student' }] });
    if (path.endsWith('/teacher/classes') && method === 'GET') return ok({ items: classes });
    if (path.endsWith('/teacher/classes') && method === 'POST') {
      const input = body();
      classes.push({
        id: '55555555-5555-4555-8555-555555555555',
        name: input.name,
        code: input.code,
        teacherName: '指导老师',
        memberCount: 0,
      });
      return ok({ id: '55555555-5555-4555-8555-555555555555' }, 201);
    }
    if (path.endsWith('/teacher/tasks/publish')) {
      publishBody = body();
      tasks.push(homework({ title: publishBody!.title, classId: classroomId }));
      return ok({ assignedCount: 1 }, 201);
    }
    if (path.endsWith('/teacher/tasks')) return ok({ items: tasks });
    if (path.endsWith('/summary')) return ok(summary);
    return undefined;
  });

  await login(page, 'teacher@example.test');
  await expect(page).toHaveURL(/\/teacher$/);
  await expect(page.getByRole('heading', { level: 1, name: '教学工作台' })).toBeVisible();
  await expect(page.locator('nav').getByText('AI 答疑')).toHaveCount(0);

  await page.getByRole('tab', { name: '班级与学生' }).click();
  await page.getByLabel('班级名称').fill('数据结构强化班');
  await page.getByLabel('班级编号').fill('DS2026');
  await page.getByRole('button', { name: '创建班级' }).click();
  await expect(page.getByText('数据结构强化班', { exact: true })).toBeVisible();
  await expect(page.getByText('编号 DS2026', { exact: true })).toBeVisible();

  await page.getByRole('tab', { name: '发布任务' }).click();
  await page.getByLabel('任务标题').fill('第三章课后题');
  await page.getByLabel('任务说明').fill('完成课后 1—5 题');
  const tomorrow = new Date(Date.now() + 86400000).toISOString().slice(0, 16);
  await page.getByLabel('截止时间').fill(tomorrow);
  await page.locator('.recipients > summary').click();
  await page.getByRole('checkbox', { name: /考研英语班/ }).check();
  await page.getByRole('button', { name: '发布任务' }).click();

  await expect.poll(() => publishBody).not.toBeNull();
  expect(publishBody!.title).toBe('第三章课后题');
  expect(publishBody!.classes).toEqual([{ classId: classroomId }]);
  await expect(page.getByText('第三章课后题', { exact: true })).toBeVisible();
});

test('老师可以批改作业并取消任务，请求带上版本号', async ({ page }) => {
  let authenticated = false;
  const reviewTask = homework({
    title: '阅读专项',
    status: 'submitted',
    version: 2,
    requiresSubmission: true,
    submission: {
      taskId,
      content: '已完成阅读训练并整理了错题',
      submittedAt: new Date().toISOString(),
      score: null,
      feedback: null,
      gradedAt: null,
      attachment: null,
    },
  });
  const cancelTarget = homework({
    id: '66666666-6666-4666-8666-666666666666',
    title: '待取消任务',
    status: 'pending',
    version: 1,
  });
  let graded: Record<string, any> | null = null;
  let cancelled: Record<string, any> | null = null;
  let current: Record<string, any>[] = [reviewTask, cancelTarget];

  await answerApi(page, (path, _method, body) => {
    if (path.endsWith('/session/csrf'))
      return ok({ token: 'test-csrf', headerName: 'X-CSRF-Token' });
    if (path.endsWith('/auth/me') && !authenticated) return unauthorized;
    if (path.endsWith('/auth/login') || path.endsWith('/auth/me')) {
      authenticated = true;
      return ok(teacherUser);
    }
    if (path.endsWith('/teacher/students'))
      return ok({ items: [{ id: student, displayName: '学习同学', loginName: 'student' }] });
    if (path.endsWith('/teacher/classes')) return ok({ items: [] });
    if (path.endsWith('/grade')) {
      const input = body();
      graded = input;
      const updated = {
        ...reviewTask,
        status: 'graded',
        version: 3,
        submission: {
          ...(reviewTask.submission as Record<string, unknown>),
          score: input.score,
          feedback: input.feedback,
          gradedAt: new Date().toISOString(),
        },
      };
      current = [updated, current[1]!];
      return ok(updated);
    }
    if (path.endsWith('/cancel')) {
      cancelled = body();
      const updated = { ...cancelTarget, status: 'cancelled', version: 2 };
      current = [current[0]!, updated];
      return ok(updated);
    }
    if (path.endsWith('/teacher/tasks')) return ok({ items: current });
    return undefined;
  });

  await login(page, 'teacher@example.test');
  await expect(page).toHaveURL(/\/teacher$/);

  await page.getByRole('tab', { name: '任务与批改' }).click();
  await expect(page.getByText('阅读专项', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '批改作业' }).click();
  await page.getByLabel('分数（0–100）').fill('92');
  await page.getByLabel('评语').fill('思路清楚，继续保持');
  await page.getByRole('button', { name: '发布成绩' }).click();

  await expect.poll(() => graded).not.toBeNull();
  expect(graded!.version).toBe(2);
  expect(graded!.score).toBe(92);
  await expect(page.locator('.task-item .score-line')).toContainText('92');

  page.on('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: '取消任务' }).click();
  await expect.poll(() => cancelled).not.toBeNull();
  expect(cancelled!.version).toBe(1);
  await expect(
    page.locator('.group').filter({ hasText: '待取消任务' }).getByText('已取消'),
  ).toBeVisible();
});

test('学生可授权老师、提交作业并完成任务，不能进入老师页面', async ({ page }) => {
  let connected = false;
  let submitted = false;
  let completed = false;
  const submitVersions: number[] = [];
  const simple = () =>
    homework({
      id: '77777777-7777-4777-8777-777777777777',
      title: '整理错题',
      requiresSubmission: false,
      status: 'pending',
    });

  const list = () => {
    if (!connected) return [];
    const gradedTask = submitted
      ? homework({
          title: '英语专项练习',
          requiresSubmission: true,
          status: 'submitted',
          version: 2,
          submission: {
            taskId,
            content: '阅读训练已完成',
            submittedAt: new Date().toISOString(),
            score: null,
            feedback: null,
            gradedAt: null,
            attachment: null,
          },
        })
      : homework({ title: '英语专项练习', requiresSubmission: true });
    return [gradedTask, completed ? { ...simple(), status: 'completed', version: 2 } : simple()];
  };

  await answerApi(page, (path, method, body) => {
    if (path.endsWith('/session/csrf'))
      return ok({ token: 'test-csrf', headerName: 'X-CSRF-Token' });
    if (path.endsWith('/auth/me') || path.endsWith('/auth/login')) return ok(studentUser);
    if (path.endsWith('/teaching/teachers'))
      return ok({ items: [{ id: teacher, displayName: '英语老师', connected }] });
    if (path.endsWith(`/teaching/teachers/${teacher}`)) {
      connected = method === 'POST';
      return ok({ teacherId: teacher, connected });
    }
    if (path.endsWith('/teaching/classes')) return ok({ items: [] });
    if (path.endsWith('/teaching/tasks')) return ok({ items: list() });
    if (method === 'GET' && /\/teaching\/tasks\/[^/]+$/.test(path)) return ok(list().find(item => path.endsWith(item.id)));
    if (path.endsWith('/submission')) {
      submitVersions.push(body().version);
      submitted = true;
      return ok(list()[0], 201);
    }
    if (path.endsWith('/complete')) {
      completed = true;
      return ok(list()[1]);
    }
    return undefined;
  });

  await page.goto('/teaching');
  await expect(page.getByRole('heading', { level: 1, name: '老师与任务' })).toBeVisible();

  const people = page.getByRole('tabpanel', { name: '老师与班级' });
  await page.getByRole('tab', { name: '老师与班级' }).click();
  await expect(page.getByRole('heading', { name: '我的指导老师' })).toBeVisible();
  await page.getByRole('button', { name: '授权指导', exact: true }).click();
  await expect(people.getByText('已授权指导')).toBeVisible();

  await page.getByRole('tab', { name: '我的任务' }).click();
  await expect(page.getByRole('heading', { name: '英语专项练习' })).toBeVisible();
  await page.getByRole('button', { name: '提交作业' }).click();
  await expect(page).toHaveURL(new RegExp('/teaching/tasks/' + taskId));
  await page.getByLabel('文字回答').fill('阅读训练已完成');
  await page.reload();
  await expect(page.getByLabel('文字回答')).toHaveValue('阅读训练已完成');
  page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: '提交作业' }).click();
  await expect.poll(() => submitVersions.length).toBe(1);
  expect(submitVersions[0]).toBe(1);
  await expect(page.getByText('等待老师批改', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: '返回任务列表', exact: true }).last().click();
  await page.getByRole('button', { name: '查看并完成' }).click();
  page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: '标记完成' }).click();
  await expect(page.getByText('已完成', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: '返回任务列表', exact: true }).last().click();

  await page.getByRole('tab', { name: '老师与班级' }).click();
  await page.getByRole('button', { name: '撤销授权' }).click();
  await expect(people.getByText('未授权', { exact: true })).toBeVisible();

  await page.goto('/teacher');
  await expect(page).toHaveURL(/\/dashboard$/);
});
