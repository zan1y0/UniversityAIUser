import { test, expect } from '@playwright/test';

test('答疑消息按提问→回复顺序展示，消息再多对话面板高度也不变', async ({ page }, info) => {
  const now = '2026-12-19T10:00:00Z';
  const student = {
    id: '11111111-1111-4111-8111-111111111111',
    email: 'student@example.test',
    displayName: '微光同学',
    activeRole: 'STUDENT',
    roles: ['STUDENT'],
    permissions: ['student:study:use'],
  };
  // 同一轮的用户消息与回复共享 contextVersion 且创建时间相同，模拟 MySQL 秒级时间戳并列。
  // 故意让回复的 UUID 排在提问之前，回归“回复显示在提问上方”的问题。
  const userId = (index: number) => `ffffffff-ffff-4fff-8fff-${String(index).padStart(12, '0')}`;
  const assistantId = (index: number) =>
    `00000000-0000-4000-8000-${String(index).padStart(12, '0')}`;
  const guidance = {
    steps: ['先整理题目条件', '再确定解题路径'],
    hints: ['注意限制条件'],
    method: '思路：先分析题目条件和解题路径。',
    sources: [],
    modelVersion: 'deepseek-flash',
  };
  const message = (index: number, role: 'user' | 'assistant') => ({
    id: role === 'user' ? userId(index) : assistantId(index),
    conversationId: '22222222-2222-4222-8222-222222222222',
    role,
    inputText: `第 ${index} 个问题`,
    status: 'completed',
    guidance: role === 'assistant' ? guidance : null,
    contextVersion: index,
    version: 1,
    createdAt: now,
  });
  const messages = Array.from({ length: 20 }, (_, offset) => {
    const index = offset + 1;
    return [message(index, 'assistant'), message(index, 'user')];
  }).flat();
  const conversation = {
    id: '22222222-2222-4222-8222-222222222222',
    subjectId: '00000000-0000-0000-0000-000000000000',
    contextVersion: 1,
    createdAt: now,
    updatedAt: now,
  };
  const envelope = (data: unknown) => ({ code: 'OK', message: 'ok', traceId: 'test', data });
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    const method = request.method();
    if (path.endsWith('/session/csrf'))
      return route.fulfill({ json: envelope({ token: 'csrf', headerName: 'X-CSRF-Token' }) });
    if (path.endsWith('/auth/me')) return route.fulfill({ json: envelope(student) });
    if (path.endsWith('/profile'))
      return route.fulfill({
        json: envelope({
          user: { id: student.id, loginName: student.email, displayName: student.displayName },
          undergraduateMajor: '计算机',
          targetProgramId: null,
          targetDate: null,
          dailyMinutes: 60,
          timezone: 'Asia/Shanghai',
          baseline: [],
          activePlanId: null,
          version: 1,
        }),
      });
    if (path === '/api/v1/qa/conversations' && method === 'POST')
      return route.fulfill({ json: envelope(conversation) });
    if (path === `/api/v1/qa/conversations/${conversation.id}/messages`) {
      if (method === 'POST')
        return route.fulfill({
          json: envelope({
            jobId: '33333333-3333-4333-8333-333333333333',
            messageId: userId(1),
            status: 'queued',
            resultUrl: '/api/v1/jobs/33333333-3333-4333-8333-333333333333',
            contextVersion: 2,
          }),
        });
      return route.fulfill({
        json: envelope({ items: messages, page: 1, pageSize: 50, total: messages.length }),
      });
    }
    if (path === '/api/v1/jobs/33333333-3333-4333-8333-333333333333')
      return route.fulfill({
        json: envelope({
          id: '33333333-3333-4333-8333-333333333333',
          kind: 'qa',
          status: 'completed',
          version: 1,
          progress: 100,
          resourceId: assistantId(1),
          resultUrl: '/api/v1/jobs/33333333-3333-4333-8333-333333333333',
          result: { kind: 'qa', message: message(1, 'assistant') },
          error: null,
          createdAt: now,
          updatedAt: now,
        }),
      });
    return route.fulfill({ json: envelope({}) });
  });
  await page.goto('/qa');
  await expect(page.locator('.chat-title')).toHaveText('研途 AI');
  // 等待进场缩放动画结束，避免把动画中的临时尺寸当成真实高度。
  await page
    .locator('.chat')
    .evaluate((node) => Promise.all(node.getAnimations().map((animation) => animation.finished)));
  const before = await page.locator('.chat').boundingBox();
  await page.getByLabel('输入问题').fill('第 1 个问题');
  await page.getByRole('button', { name: '发送', exact: true }).click();
  await expect(page.locator('.message')).toHaveCount(40);
  const roles = await page
    .locator('.message')
    .evaluateAll((nodes) =>
      nodes.map((node) => (node.classList.contains('user') ? 'user' : 'assistant')),
    );
  expect(roles).toEqual(Array.from({ length: 20 }, () => ['user', 'assistant']).flat());
  await expect(page.locator('.message').first()).toContainText('第 1 个问题');
  await expect(page.locator('.message').first()).toHaveClass(/\buser\b/);
  const after = await page.locator('.chat').boundingBox();
  expect(Math.abs(after!.height - before!.height)).toBeLessThan(1);
  expect(after!.height).toBeLessThanOrEqual(720);
  const scrollable = await page
    .locator('.messages')
    .evaluate((node) => node.scrollHeight > node.clientHeight);
  expect(scrollable).toBe(true);
  await expect(page.getByLabel('输入问题')).toBeVisible();
  await page.screenshot({ path: info.outputPath('qa-live.png') });
});
