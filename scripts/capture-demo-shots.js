/**
 * 重抓答辩演示截图：用当前 monorepo 前端与演示台，输出到 docs/demo-shots/。
 *
 * 依赖 frontend/node_modules 里的 playwright，浏览器走本机 Edge（无需额外下载）。
 * 每张图失败都不会中断后面，最后打印成功/失败清单。
 *
 * 用法：
 *   node scripts/capture-demo-shots.js
 *   node scripts/capture-demo-shots.js --email student@example.test --password Passw0rd!
 */
const path = require('path');
const fs = require('fs');

const ROOT = path.resolve(__dirname, '..');
const { chromium } = require(path.join(ROOT, 'frontend', 'node_modules', 'playwright'));

const args = process.argv.slice(2);
function arg(name, def) {
  const i = args.indexOf('--' + name);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
}

const WEB = arg('web', 'http://127.0.0.1:5174');
const CONSOLE = arg('console', 'http://127.0.0.1:5180');
const EMAIL = arg('email', 'student@example.test');
const PASSWORD = arg('password', 'Passw0rd!');
const OUT = path.join(ROOT, 'docs', 'demo-shots');

const results = [];

async function shot(page, name, note) {
  const file = path.join(OUT, name + '.png');
  await page.screenshot({ path: file });
  const size = fs.statSync(file).size;
  results.push({ name, ok: true, size });
  console.log(`  [OK]   ${name}.png  ${(size / 1024).toFixed(0)}KB  ${note || ''}`);
}

async function step(name, fn) {
  try {
    await fn();
  } catch (e) {
    results.push({ name, ok: false, error: e.message });
    console.log(`  [FAIL] ${name}: ${e.message.split('\n')[0]}`);
  }
}

(async () => {
  if (!fs.existsSync(OUT)) fs.mkdirSync(OUT, { recursive: true });

  const browser = await chromium.launch({ channel: 'msedge', headless: true });
  const context = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    deviceScaleFactor: 1.5,
    locale: 'zh-CN',
  });
  const page = await context.newPage();
  page.setDefaultTimeout(20000);

  // 01 登录页
  await step('01-login', async () => {
    await page.goto(WEB + '/login', { waitUntil: 'networkidle' });
    await page.waitForTimeout(800);
    await shot(page, '01-login', '登录页');
  });

  // 登录
  await step('login', async () => {
    await page.fill('#email', EMAIL);
    await page.fill('#password', PASSWORD);
    await page.click('form.auth-form button[type="submit"]');
    await page.waitForURL(/\/(dashboard|home)/, { timeout: 20000 });
    await page.waitForTimeout(1500);
  });

  // 02 工作台
  await step('02-dashboard', async () => {
    await page.goto(WEB + '/dashboard', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    await shot(page, '02-dashboard', '学习工作台');
  });

  // 03 刷题页初始态
  await step('03-practice-start', async () => {
    await page.goto(WEB + '/practice', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1200);
    // 选数学：演示历史都在数学科目，推荐才会走模型而不是规则兜底
    const subject = page.locator('label.field', { hasText: '学科' }).locator('select');
    if (await subject.count()) {
      const opts = await subject.locator('option').allTextContents();
      const math = opts.find((t) => t.includes('数学'));
      if (math) await subject.selectOption({ label: math });
    }
    await page.waitForTimeout(600);
    await shot(page, '03-practice-start', '练习未开始');
  });

  // 04 生成练习后的题目
  await step('04-practice-question', async () => {
    const gen = page.getByRole('button', { name: /生成练习|重新生成/ }).first();
    await gen.click();
    await page.waitForTimeout(2500);
    await shot(page, '04-practice-question', '题目已生成');
  });

  // 05 作答（故意选错）后
  await step('05-practice-wrong', async () => {
    const options = page.locator('button.q-option');
    const count = await options.count();
    if (count >= 1) {
      // 选最后一个选项，通常是干扰项，用来演示判错后的解析
      await options.nth(count - 1).click();
      await page.waitForTimeout(400);
    }
    const submit = page.getByRole('button', { name: /提交答案|提交|交卷/ }).first();
    await submit.click();
    // 等判定面板或「正确答案」徽标出现，确认提交真的生效再截图
    await page
      .locator('.dash-notice.is-wrong, .dash-notice.is-right, .q-badge')
      .first()
      .waitFor({ state: 'visible', timeout: 15000 })
      .catch(() => {});
    await page.waitForTimeout(1200);
    await shot(page, '05-practice-wrong', '提交后的判定与解析');
  });

  // 06 错题本
  await step('06-wrongbook-tab', async () => {
    await page.goto(WEB + '/wrong-book', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    await shot(page, '06-wrongbook-tab', '错题本入口');
  });

  // 07 错题本详情
  await step('07-wrongbook-page', async () => {
    const btn = page.getByRole('button', { name: /错题本|复习|查看/ }).first();
    if (await btn.count()) {
      await btn.click().catch(() => {});
      await page.waitForTimeout(1500);
    }
    await shot(page, '07-wrongbook-page', '错题本列表');
  });

  // 08 演示台总览
  await step('08-console-overview', async () => {
    await page.goto(CONSOLE + '/', { waitUntil: 'networkidle' });
    await page.waitForTimeout(2000);
    await shot(page, '08-console-overview', '模型演示台');
  });

  // 09 对比实验
  await step('09-console-compare', async () => {
    await page.click('#btnCompare');
    await page.waitForTimeout(4000);
    await shot(page, '09-console-compare', '同知识点只改对错');
  });

  // 10 答对后掌握度刷新
  await step('10-console-answer', async () => {
    await page.click('#btnRight');
    await page.waitForTimeout(2500);
    await page.click('#btnRefresh').catch(() => {});
    await page.waitForTimeout(1500);
    await shot(page, '10-console-answer', '作答后掌握度');
  });

  await browser.close();

  const ok = results.filter((r) => r.ok).length;
  const bad = results.filter((r) => !r.ok);
  console.log(`\n完成：成功 ${ok} 张，失败 ${bad.length} 张`);
  bad.forEach((b) => console.log(`  - ${b.name}: ${b.error}`));
  process.exit(bad.length ? 1 : 0);
})();
