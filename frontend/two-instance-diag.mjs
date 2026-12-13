import { chromium } from 'playwright'
const PASSWORD = process.env.LOCAL_STUDENT_PASSWORD || 'Local-Password-123456'
const A = 'http://127.0.0.1:5173', B = 'http://127.0.0.1:5174'
const accounts = { first: ['student@example.test'], second: ['student2@example.test'] }
const browser = await chromium.launch({ channel: 'msedge' })
const out = {}
for (const [name, base, email] of [['A', A, 'student@example.test'], ['B', B, 'student2@example.test']]) {
  const ctx = await browser.newContext()
  const csrf = (await (await ctx.request.get(`${base}/api/v1/session/csrf`)).json()).data.token
  const login = await ctx.request.post(`${base}/api/v1/auth/login`, { headers: { 'X-CSRF-Token': csrf }, data: { email, password: PASSWORD } })
  const peer = name === 'A' ? '10000000-0000-4000-8000-000000000002' : '10000000-0000-4000-8000-000000000001'
  const history = await (await ctx.request.get(`${base}/api/v1/messages/chats/${peer}?limit=10`)).json()
  const overview = await (await ctx.request.get(`${base}/api/v1/messages/overview`)).json()
  out[name] = { login: login.status(), history: (history.data?.items || []).map(i => `${i.id}:${i.senderId.slice(-2)}:${i.content}`), hasMore: history.data?.hasMore, unread: overview.data?.unreadChats }
  await ctx.close()
}
console.log(JSON.stringify(out, null, 2))
await browser.close()
