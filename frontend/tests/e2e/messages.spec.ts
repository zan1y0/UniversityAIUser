import { test, expect, type Page } from '@playwright/test';

const me = '11111111-1111-4111-8111-111111111111';
const peer = '22222222-2222-4222-8222-222222222222';
const applicant = '33333333-3333-4333-8333-333333333333';
const requestId = '44444444-4444-4444-8444-444444444444';
const taskId = '55555555-5555-4555-8555-555555555555';
const stamp = '2026-11-22T08:00:00Z';
async function backToList(page: Page) {
  const back = page.getByRole('button', { name: '返回消息列表' });
  if (await back.isVisible()) await back.click();
}

test('我的消息支持好友验证、分页历史、失败重试、教学通知和响应式布局', async ({
  page,
}, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  let revision = 1,
    read = false,
    noticeRead = false,
    accepted = false,
    sendAttempts = 0;
  const sentIds: string[] = [];
  const sent: {
    id: number;
    senderId: string;
    recipientId: string;
    clientId: string;
    content: string;
    createdAt: string;
  }[] = [];
  const history = [1, 2, 3].map((id) => ({
    id,
    senderId: peer,
    recipientId: me,
    clientId: `${String(id).padStart(8, '0')}-1111-4111-8111-111111111111`,
    content: `复习消息 ${id}`,
    createdAt: stamp,
  }));
  await page.route('**/api/v1/**', async (route) => {
    const req = route.request(),
      url = new URL(req.url()),
      path = url.pathname;
    if (path.endsWith('/events')) {
      await route.fulfill({ contentType: 'text/event-stream', body: ': connected\n\n' });
      return;
    }
    let data: unknown = {};
    if (path.endsWith('/auth/me'))
      data = {
        id: me,
        displayName: '陈老师',
        activeRole: 'TEACHER',
        roles: ['TEACHER'],
        permissions: ['teacher:task:read'],
      };
    else if (path.endsWith('/session/csrf'))
      data = { token: 'test-csrf', headerName: 'X-CSRF-Token' };
    else if (path.endsWith('/messages/overview'))
      data = {
        unreadChats: read ? 0 : 3,
        unreadNotices: noticeRead ? 0 : 1,
        pendingRequests: accepted ? 0 : 1,
        revision: String(revision),
      };
    else if (path.endsWith('/messages/friends') && req.method() === 'GET')
      data = {
        items: [
          { id: peer, displayName: '林同学' },
          ...(accepted ? [{ id: applicant, displayName: '周同学' }] : []),
        ],
      };
    else if (path.endsWith('/messages/requests') && req.method() === 'GET')
      data = {
        items: [
          {
            id: requestId,
            senderId: applicant,
            recipientId: me,
            displayName: '周同学',
            greeting: '老师好，一起交流学习',
            status: accepted ? 'accepted' : 'pending',
            updatedAt: stamp,
          },
        ],
      };
    else if (path.endsWith('/respond')) {
      accepted = true;
      revision++;
      data = { id: requestId };
    } else if (path.endsWith('/messages/users'))
      data = { items: [{ id: applicant, displayName: '周同学', friend: accepted }] };
    else if (path.endsWith('/messages/requests') && req.method() === 'POST')
      data = { id: requestId };
    else if (path.endsWith('/messages/conversations'))
      data = {
        items: [
          {
            id: peer,
            displayName: '林同学',
            content: sent.at(-1)?.content || '复习消息 3',
            createdAt: stamp,
            lastId: sent.at(-1)?.id || 3,
            unread: read ? 0 : 3,
          },
        ],
      };
    else if (path.endsWith(`/messages/chats/${peer}/read`)) {
      read = true;
      revision++;
      data = { lastReadId: req.postDataJSON().lastReadId };
    } else if (path.endsWith(`/messages/chats/${peer}`) && req.method() === 'GET')
      data = {
        items: url.searchParams.has('before')
          ? history.slice(0, 2)
          : [...history.slice(2), ...sent],
        hasMore: !url.searchParams.has('before'),
        friend: true,
        peerReadId: 0,
      };
    else if (path.endsWith(`/messages/chats/${peer}`) && req.method() === 'POST') {
      const body = req.postDataJSON();
      sentIds.push(body.clientId);
      sendAttempts++;
      if (sendAttempts === 1) {
        await route.fulfill({
          status: 503,
          json: {
            code: 'UNAVAILABLE',
            message: '网络暂时不可用，请重试',
            traceId: 'test',
            data: null,
          },
        });
        return;
      }
      const message = {
        id: 4,
        senderId: me,
        recipientId: peer,
        clientId: body.clientId,
        content: body.content,
        createdAt: stamp,
      };
      sent.push(message);
      revision++;
      data = message;
    } else if (path.endsWith('/messages/notices'))
      data = {
        items: [
          {
            id: 1,
            actorId: peer,
            actorName: '林同学',
            taskId,
            kind: 'task.submitted',
            title: '收到学生作业',
            content: '学生提交了作业：数学专项练习',
            createdAt: stamp,
            read: noticeRead,
          },
        ],
        hasMore: false,
      };
    else if (
      path.endsWith('/messages/notices/1/read') ||
      path.endsWith('/messages/notices/read-all')
    ) {
      noticeRead = true;
      revision++;
      data = path.endsWith('read-all') ? { read: true } : { id: 1 };
    } else if (
      path.endsWith('/teacher/classes') ||
      path.endsWith('/teacher/students') ||
      path.endsWith('/teacher/tasks')
    )
      data = { items: [] };
    else {
      await route.fulfill({
        status: 404,
        json: { code: 'NOT_FOUND', message: path, traceId: 'test', data: null },
      });
      return;
    }
    await route.fulfill({ json: { code: 'OK', message: 'ok', traceId: 'test', data } });
  });
  await page.goto('/messages');
  await expect(page.getByRole('heading', { name: '我的消息', exact: true }).first()).toBeVisible();
  await expect(page.locator('.page-heading')).toHaveCount(0);
  await expect(page.getByRole('button', { name: '添加好友', exact: true })).toHaveCount(1);
  await expect(page.locator('.message-panel')).toBeEmpty();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  await expect(page.getByText('让交流，陪伴每一步成长')).toHaveCount(0);
  const bounds = await page.locator('.messenger').boundingBox();
  const topbar = await page.locator('.topbar').boundingBox();
  const workspace = await page.locator('.workspace').boundingBox();
  expect(Math.abs(bounds!.y - topbar!.y - topbar!.height)).toBeLessThanOrEqual(1);
  expect(Math.abs(bounds!.x - workspace!.x)).toBeLessThanOrEqual(1);
  expect(Math.abs(bounds!.width - workspace!.width)).toBeLessThanOrEqual(1);
  expect(Math.abs(bounds!.y + bounds!.height - page.viewportSize()!.height)).toBeLessThanOrEqual(1);
  await page.getByRole('button', { name: '林同学' }).click();
  await expect(page.locator('.bubble').filter({ hasText: '复习消息 3' })).toBeVisible();
  await page.getByRole('button', { name: '加载更早的消息' }).click();
  await expect(page.locator('.bubble').filter({ hasText: '复习消息 1' })).toBeVisible();
  await page.getByRole('textbox', { name: '消息内容' }).fill('老师收到了，继续加油！😊');
  await page.getByRole('button', { name: '发送', exact: true }).click();
  await page.getByRole('button', { name: '点击重试', exact: true }).click();
  await expect(page.locator('.bubble').filter({ hasText: '老师收到了，继续加油！😊' })).toHaveCount(
    1,
  );
  await expect(page.locator('.receipt').last()).toHaveText('已发送');
  expect(sentIds).toHaveLength(2);
  expect(sentIds[0]).toBe(sentIds[1]);
  await page.screenshot({ path: testInfo.outputPath('messages-chat.png'), fullPage: true });
  const horizontalOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth > window.innerWidth,
  );
  expect(horizontalOverflow).toBe(false);

  await backToList(page);
  await page.getByRole('button', { name: '通讯录', exact: true }).click();
  await page.getByRole('button', { name: /新的朋友/ }).click();
  await expect(page.getByText('老师好，一起交流学习')).toBeVisible();
  await page.getByRole('button', { name: '接受', exact: true }).click();
  await expect(page.getByText('已添加', { exact: true })).toBeVisible();
  await backToList(page);
  await page.getByRole('button', { name: '添加好友', exact: true }).first().click();
  await page.getByPlaceholder('输入对方的邮箱或 ID').fill('student@example.test');
  await page.getByRole('button', { name: '查找', exact: true }).click();
  await expect(page.getByRole('dialog').getByText('已是好友')).toBeVisible();
  await page.getByRole('button', { name: '关闭添加好友' }).click();
  await page.getByRole('button', { name: /教学通知 任务发布/ }).click();
  await expect(page.getByText('学生提交了作业：数学专项练习')).toBeVisible();
  await page.getByRole('button', { name: '标为已读' }).click();
  await expect(
    page.locator('.notice-card footer').getByText('已读', { exact: true }),
  ).toBeVisible();
  await page.getByRole('button', { name: '查看任务' }).click();
  await expect(page).toHaveURL(new RegExp(`/teacher\\?taskId=${taskId}`));
  expect(errors).toEqual([]);
});
