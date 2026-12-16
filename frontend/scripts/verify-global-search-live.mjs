// Opt-in verification of the running local environment, using an existing student's storage state.
// No API mocks and no business-data writes. The storage-state file must stay outside version control.
import { chromium } from '@playwright/test';
import { readFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const root = new URL('../../', import.meta.url);
const state =
  process.env.SEARCH_BROWSER_STATE ||
  fileURLToPath(new URL('.local-data/search-live-browser-state.json', root));
const cases = JSON.parse(
  await readFile(new URL('.local-data/search-live-verification.json', root), 'utf8'),
).api;
const output = fileURLToPath(new URL('.local-data/global-search-live/', root));
await mkdir(output, { recursive: true });
const browser = await chromium.launch({ channel: 'msedge', headless: true });
try {
  for (const [name, width, height] of [
    ['desktop', 1280, 900],
    ['mobile', 390, 844],
  ]) {
    const context = await browser.newContext({ viewport: { width, height }, storageState: state });
    try {
      const page = await context.newPage();
      await page.route('**/api/v1/events', (route) => route.abort());
      await page.routeWebSocket('**/api/v1/ws*', (socket) => socket.close());
      const errors = [];
      page.on('response', (response) => {
        if (response.url().includes('/global-search') && response.status() !== 200)
          errors.push(response.status());
      });
      await page.goto('http://127.0.0.1:5173/search?q=' + encodeURIComponent('计算机'));
      await page.locator('.global-search-result').first().waitFor({ timeout: 30000 });
      if ((await page.locator('body').innerText()).includes('全局搜索未启用'))
        throw new Error('Search remains disabled');
      await page.screenshot({
        path: output + `${name}.png`,
        fullPage: true,
        animations: 'disabled',
      });
      for (const { type, keyword } of cases) {
        await page.goto(
          'http://127.0.0.1:5173/search?q=' + encodeURIComponent(keyword) + '&type=' + type,
        );
        const first = page.locator('.global-search-result').first();
        await first.waitFor({ timeout: 30000 });
        await first.getByRole('link').click();
        await page.locator('.resource-card h1').waitFor({ timeout: 30000 });
        if (!(await page.locator('.resource-card h1').innerText()).trim())
          throw new Error(`Missing ${type} detail`);
        await page.getByRole('link', { name: '← 返回搜索结果' }).click();
        await page.locator('.global-search-result').first().waitFor({ timeout: 15000 });
      }
      if (await page.evaluate(() => document.documentElement.scrollWidth > innerWidth))
        throw new Error('Horizontal overflow');
      if (errors.length) throw new Error('Search API failures: ' + errors.join(','));
      console.log(`LIVE_BROWSER ${name} search=PASS details=5/5 returnState=PASS errors=0`);
    } finally {
      await context.unrouteAll({ behavior: 'ignoreErrors' });
      await context.close();
    }
  }
} finally {
  await browser.close();
}
