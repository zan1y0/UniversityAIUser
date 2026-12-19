// 真实浏览器验收，由 TeachingBrowserIntegrationTests 启动隔离 H2 后端。
import { chromium } from 'playwright';
import assert from 'node:assert/strict';
const browser = await chromium.launch({
  channel: process.env.PLAYWRIGHT_CHANNEL || 'msedge',
  headless: true,
});
const baseURL = 'http://127.0.0.1:15174';
const password = 'Local-Teaching-123456';
const studentId = '10000000-0000-4000-8000-000000000001';
const teacherId = '10000000-0000-4000-8000-000000000002';
async function api(ctx, method, path, data, status = 200) {
  const headers = {};
  if (method !== 'GET') {
    const csrf = await ctx.request.get('/api/v1/session/csrf');
    headers['X-CSRF-Token'] = (await csrf.json()).data.token;
  }
  const result = await ctx.request.fetch('/api/v1' + path, { method, headers, data });
  const body = await result.json();
  assert.equal(result.status(), status, JSON.stringify(body));
  return body.data;
}
async function login(name) {
  const ctx = await browser.newContext({ baseURL, viewport: { width: 1280, height: 800 } });
  await api(ctx, 'POST', '/auth/login', { email: name + '@example.test', password });
  return ctx;
}
async function isText(page, text) {
  await page.getByText(text, { exact: true }).first().waitFor({ timeout: 20000 });
}
async function submit(page) {
  page.once('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: '提交作业', exact: true }).click();
  try {
    await isText(page, '等待老师批改');
  } catch (e) {
    console.log('SUBMIT PAGE', await page.locator('body').innerText());
    throw e;
  }
}
async function publish(ctx, title, deadline = Date.now() + 120000) {
  return api(
    ctx,
    'POST',
    '/teacher/tasks',
    {
      studentId,
      title,
      description: '作业说明\n保留换行',
      assignment: '请作答',
      deadline: new Date(deadline).toISOString(),
      requiresSubmission: true,
    },
    201,
  );
}
try {
  const student = await login('student'),
    teacher = await login('teacher'),
    other = await login('other');
  await api(student, 'POST', '/teaching/teachers/' + teacherId);
  const task = await publish(teacher, 'Browser homework text');
  const page = await student.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('requestfailed', (r) => console.log('REQUEST FAILED', r.method(), r.url(), r.failure()));
  page.on('response', (r) => {
    if (r.url().includes('/api/v1') && r.status() >= 400)
      console.log('RESPONSE', r.status(), r.url());
  });
  await page.goto('/teaching');
  await page.getByRole('button', { name: /消息通知/ }).click();
  await page.getByRole('button', { name: /Browser homework text/ }).click();
  await page.waitForURL('**/teaching/tasks/' + task.id);
  console.log('PASS notification navigation');
  await page.getByLabel('文字回答').fill('answer saved in draft');
  await page.reload();
  await page.getByLabel('文字回答').waitFor();
  assert.equal(await page.getByLabel('文字回答').inputValue(), 'answer saved in draft');
  await submit(page);
  assert.equal(
    (await api(student, 'GET', '/teaching/tasks/' + task.id)).submission.content,
    'answer saved in draft',
  );
  assert.equal(
    await page.evaluate(
      (id) => localStorage.getItem('teaching-answer:10000000-0000-4000-8000-000000000001:' + id),
      task.id,
    ),
    null,
  );
  await api(other, 'GET', '/teaching/tasks/' + task.id, undefined, 404);
  await other.close();
  await api(
    student,
    'POST',
    '/teaching/tasks/' + task.id + '/submission',
    { version: 1, content: 'duplicate' },
    409,
  );
  const tp = await teacher.newPage();
  await tp.goto('/teacher');
  await tp.getByRole('tab', { name: '任务与批改' }).click();
  const card = tp.locator('#teaching-task-' + task.id);
  await card.getByRole('button', { name: '批改作业' }).click();
  await card.getByLabel('分数（0–100）').fill('91');
  await card.getByLabel('评语').fill('Good answer');
  await card.getByRole('button', { name: '发布成绩' }).click();
  await page.reload();
  await isText(page, '成绩 91 / 100');
  await isText(page, '教师评语：Good answer');
  console.log(
    'PASS notification -> detail -> reload draft -> text -> grade -> score, duplicate and unauthorized',
  );
  await tp.close();
  const attachment = await publish(teacher, 'Browser pure attachment');
  await page.getByRole('link', { name: '返回任务列表', exact: true }).last().click();
  await page.getByRole('heading', { name: attachment.title }).click();
  await page.waitForURL('**/teaching/tasks/' + attachment.id);
  await page.goBack();
  await page.waitForURL('**/teaching');
  await page
    .locator('#teaching-task-' + attachment.id)
    .getByRole('button', { name: '提交作业' })
    .click();
  await page.waitForURL('**/teaching/tasks/' + attachment.id);
  const image = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aEOYAAAAASUVORK5CYII=',
    'base64',
  );
  await page
    .locator('.task-detail input[type=file]')
    .first()
    .setInputFiles({ name: 'answer.png', mimeType: 'image/png', buffer: image });
  await page.getByRole('button', { name: '放大预览所选图片' }).click();
  await page.getByRole('button', { name: '关闭预览' }).click();
  await submit(page);
  assert.equal(
    (await api(student, 'GET', '/teaching/tasks/' + attachment.id)).submission.attachment.fileName,
    'answer.png',
  );
  await page.getByRole('button', { name: '预览', exact: true }).click();
  await page.getByRole('dialog', { name: '图片预览' }).waitFor();
  await page.getByRole('button', { name: '关闭预览' }).click();
  console.log('PASS list title -> browser back -> pure image attachment and preview');
  const large = await publish(teacher, 'Browser large attachment');
  await page.goto('/teaching?taskId=' + large.id);
  await page.waitForURL('**/teaching/tasks/' + large.id);
  await page
    .locator('.task-detail input[type=file]')
    .first()
    .setInputFiles({
      name: 'large.bin',
      mimeType: 'application/octet-stream',
      buffer: Buffer.alloc(9 * 1024 * 1024, 37),
    });
  await page.getByLabel('文字回答').fill('large attachment with text');
  await submit(page);
  assert.equal(
    (await api(student, 'GET', '/teaching/tasks/' + large.id)).submission.attachment.sizeBytes,
    9 * 1024 * 1024,
  );
  console.log('PASS legacy route -> 9 MiB chunked attachment with text');
  const late = await publish(teacher, 'Browser overdue', Date.now() + 5000);
  await page.getByRole('link', { name: '打开我的消息' }).click();
  await page.waitForURL('**/messages');
  await page.getByText('教学通知', { exact: true }).first().click();
  await page
    .locator('.teaching-notice')
    .filter({ hasText: late.title })
    .first()
    .getByRole('button', { name: /查看任务/ })
    .click();
  await page.waitForURL('**/teaching/tasks/' + late.id);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByText('任务已逾期，仍可补交或完成。').waitFor({ timeout: 20000 });
  await page.getByLabel('文字回答').fill('late');
  await submit(page);
  await page.getByText(/逾期提交/).waitFor();
  console.log('PASS message center -> mobile overdue submission');
  const simple = await api(
    teacher,
    'POST',
    '/teacher/tasks',
    {
      studentId,
      title: 'Browser simple task',
      description: '完成即可',
      deadline: new Date(Date.now() + 120000).toISOString(),
      requiresSubmission: false,
    },
    201,
  );
  await page.goto('/teaching?task=' + simple.id);
  await page.waitForURL('**/teaching/tasks/' + simple.id);
  page.once('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: '标记完成' }).click();
  await isText(page, '已完成');
  await page.reload();
  await isText(page, '已完成');
  assert.equal(await page.getByLabel('文字回答').count(), 0);
  const cancelled = await publish(teacher, 'Browser cancelled task');
  await api(teacher, 'PATCH', '/teacher/tasks/' + cancelled.id + '/cancel', { version: 1 });
  await page.getByRole('link', { name: '返回任务列表', exact: true }).last().click();
  await page.locator('#teaching-task-' + cancelled.id).click();
  await page.waitForURL('**/teaching/tasks/' + cancelled.id);
  await isText(page, '已取消');
  assert.equal(await page.getByRole('button', { name: '提交作业', exact: true }).count(), 0);
  console.log('PASS complete and cancelled tasks are accessible and read-only');
} finally {
  await browser.close();
}
