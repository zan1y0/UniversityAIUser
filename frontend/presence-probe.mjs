import { chromium } from 'playwright'
const PASSWORD = process.env.LOCAL_STUDENT_PASSWORD || 'Local-Password-123456'
const A = 'http://127.0.0.1:5173', B = 'http://127.0.0.1:5174'
const first = { email: 'student@example.test', name: '本地联调同学' }
const second = { email: 'student2@example.test', name: '第二位本地联调同学' }
const login = async (ctx, base, email) => {
  const token = (await (await ctx.request.get(`${base}/api/v1/session/csrf`)).json()).data.token
  const r = await ctx.request.post(`${base}/api/v1/auth/login`, { headers: { 'X-CSRF-Token': token }, data: { email, password: PASSWORD } })
  if (!r.ok()) throw new Error('login ' + r.status())
}
const open = async (page, name) => {
  await page.getByRole('button', { name: '通讯录', exact: true }).click()
  const row = page.locator('.contact-row', { hasText: name }).first()
  await row.waitFor({ timeout: 30000 })
  await row.click()
  await page.locator('textarea[aria-label="消息内容"]').waitFor({ timeout: 30000 })
}
const header = async (page) => (await page.locator('.panel-header small').first().textContent().catch(() => null))?.trim()
const bA = await chromium.launch({ channel: 'msedge' })
const bB = await chromium.launch({ channel: 'msedge' })
const cA = await bA.newContext(), cB = await bB.newContext()
await login(cA, A, first.email)
await login(cB, B, second.email)
const pA = await cA.newPage(), pB = await cB.newPage()
await pA.goto(`${A}/messages`); await pB.goto(`${B}/messages`)
await open(pA, second.name); await open(pB, first.name)
await new Promise((r) => setTimeout(r, 4000))
console.log('B header while both online:', await header(pB))
console.log('A header while both online:', await header(pA))
await pB.reload(); await open(pB, first.name)
await new Promise((r) => setTimeout(r, 4000))
console.log('B header after reload (snapshot path):', await header(pB))
await pA.reload(); await open(pA, second.name); await new Promise((r) => setTimeout(r, 4000)); console.log('A header after reload (snapshot path):', await header(pA))
await bA.close(); await bB.close()
