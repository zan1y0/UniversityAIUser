// 双实例双浏览器双账号验收：A -> 8080/5173，B -> 8081/5174，共享同一个 H2（TCP）数据库。
import { chromium } from 'playwright'
import { writeFileSync, mkdirSync } from 'node:fs'

const PASSWORD = process.env.LOCAL_STUDENT_PASSWORD || 'Local-Password-123456'
const FIRST = { id: '10000000-0000-4000-8000-000000000001', email: 'student@example.test', name: '本地联调同学' }
const SECOND = { id: '10000000-0000-4000-8000-000000000002', email: 'student2@example.test', name: '第二位本地联调同学' }
const A_BASE = 'http://127.0.0.1:5173'
const B_BASE = 'http://127.0.0.1:5174'
const OUT = 'D:/STUDY/UniversityAIUser/.tmp'
mkdirSync(OUT, { recursive: true })
const results = { startedAt: new Date().toISOString(), steps: [] }
const step = (name, detail) => {
  results.steps.push({ name, at: Date.now(), detail })
  console.log(`[step] ${name}${detail ? ' :: ' + JSON.stringify(detail) : ''}`)
}

async function login(context, base, account) {
  const csrfResponse = await context.request.get(`${base}/api/v1/session/csrf`)
  const token = (await csrfResponse.json()).data.token
  const response = await context.request.post(`${base}/api/v1/auth/login`, {
    headers: { 'X-CSRF-Token': token },
    data: { email: account.email, password: PASSWORD },
  })
  if (!response.ok()) throw new Error(`login ${account.email} failed: ${response.status()} ${await response.text()}`)
  step(`login ${account.email} via ${base}`, { status: response.status() })
}

async function openChat(page, name) {
  await page.getByRole('button', { name: '通讯录', exact: true }).click()
  const row = page.locator('.contact-row', { hasText: name }).first()
  await row.waitFor({ timeout: 30000 })
  await row.click()
  await page.locator('textarea[aria-label="消息内容"]').waitFor({ timeout: 30000 })
}

async function send(page, text) {
  await page.locator('textarea[aria-label="消息内容"]').fill(text)
  await page.getByRole('button', { name: '发送', exact: true }).click()
}

const bubbles = (page, text) => page.locator('.chat-message .bubble', { hasText: text })

async function restHasMessage(context, base, peerId, text) {
  for (let i = 0; i < 10; i++) {
    const history = await (await context.request.get(`${base}/api/v1/messages/chats/${peerId}?limit=5`)).json()
    if ((history.data?.items || []).some((item) => item.content === text)) return true
    await new Promise((r) => setTimeout(r, 500))
  }
  return false
}

async function visibleWithin(page, text, ms) {
  try {
    await bubbles(page, text).first().waitFor({ timeout: ms })
    return true
  } catch {
    return false
  }
}

async function main() {
  const browserA = await chromium.launch({ channel: 'msedge' })
  const browserB = await chromium.launch({ channel: 'msedge' })
  const contextA = await browserA.newContext({ viewport: { width: 1440, height: 900 } })
  const contextB = await browserB.newContext({ viewport: { width: 1440, height: 900 } })
  const wsA = []
  const wsB = []
  try {
    await login(contextA, A_BASE, FIRST)
    await login(contextB, B_BASE, SECOND)

    // 建立好友关系：A 申请 via 8080，B 通过 via 8081（两实例共享数据库）。已是好友时跳过。
    const csrfA = await (await contextA.request.get(`${A_BASE}/api/v1/session/csrf`)).json()
    const tokenA = csrfA.data.token
    const applyResponse = await contextA.request.post(`${A_BASE}/api/v1/messages/requests`, {
      headers: { 'X-CSRF-Token': tokenA },
      data: { userId: SECOND.id },
    })
    const applyBody = await applyResponse.text()
    step('A apply friend request via 8080', { status: applyResponse.status(), body: applyBody })
    if (applyResponse.status() !== 200 && !applyBody.includes('已经是好友')) throw new Error('apply failed: ' + applyBody)

    const csrfBResponse = await contextB.request.get(`${B_BASE}/api/v1/session/csrf`)
    const tokenB = (await csrfBResponse.json()).data.token
    const requests = await (await contextB.request.get(`${B_BASE}/api/v1/messages/requests`)).json()
    const requestRow = (requests.data.items || []).find((item) => item.senderId === FIRST.id)
    if (requestRow) {
      const respondResponse = await contextB.request.post(`${B_BASE}/api/v1/messages/requests/${requestRow.id}/respond`, {
        headers: { 'X-CSRF-Token': tokenB },
        data: { accept: true },
      })
      step('B accept friend request via 8081', { status: respondResponse.status(), requestId: requestRow.id })
    } else {
      step('friend request already settled (skip accept)', { pendingRequests: (requests.data.items || []).length })
    }

    const pageA = await contextA.newPage()
    const pageB = await contextB.newPage()
    pageA.on('websocket', (ws) => wsA.push(ws.url()))
    pageB.on('websocket', (ws) => wsB.push(ws.url()))
    pageA.on('pageerror', (e) => step('pageerror A', { message: String(e) }))
    pageB.on('pageerror', (e) => step('pageerror B', { message: String(e) }))
    pageA.on('console', (m) => { if (m.type() === 'error') step('console A', { text: m.text().slice(0, 300) }) })
    pageB.on('console', (m) => { if (m.type() === 'error') step('console B', { text: m.text().slice(0, 300) }) })

    await pageA.goto(`${A_BASE}/messages`)
    await pageB.goto(`${B_BASE}/messages`)
    await openChat(pageA, SECOND.name)
    await openChat(pageB, FIRST.name)
    const railA = await pageA.locator('.rail-bottom').getAttribute('title')
    const railB = await pageB.locator('.rail-bottom').getAttribute('title')
    step('both pages opened chat', { wsA, wsB, railA, railB })

    // 1) A 发送：A 自己（同实例）立即看到；B（另一实例）是否会实时收到？
    const fromA = `two-instance-A-${Date.now()}`
    await send(pageA, fromA)
    const aSelf = await visibleWithin(pageA, fromA, 10000)
    step('A sees own message', { visible: aSelf })
    const bLive = await visibleWithin(pageB, fromA, 8000)
    step('B sees A message live (cross-instance)', { visible: bLive, bRail: await pageB.locator('.rail-bottom').getAttribute('title') })

    await pageB.screenshot({ path: `${OUT}/two-instance-b-before-reload.png` })
    await pageB.reload()
    await openChat(pageB, FIRST.name)
    const bAfterReload = await visibleWithin(pageB, fromA, 15000)
    step('B sees A message after reload (REST from shared DB)', { visible: bAfterReload })

    // 2) B 回复：A 是否实时收到？
    const fromB = `two-instance-B-${Date.now()}`
    await send(pageB, fromB)
    const bSelf = await visibleWithin(pageB, fromB, 10000)
    const bBubbleClass = await pageB.locator('.chat-message', { hasText: fromB }).first().getAttribute('class').catch(() => null)
    const bCommitted = await restHasMessage(contextB, B_BASE, FIRST.id, fromB)
    step('B sees own message', { visible: bSelf, bubbleClass: bBubbleClass, committed: bCommitted, railB: await pageB.locator('.rail-bottom').getAttribute('title') })
    const aLive = await visibleWithin(pageA, fromB, 8000)
    step('A sees B message live (cross-instance)', { visible: aLive })
    await pageA.reload()
    await openChat(pageA, SECOND.name)
    const aAfterReload = await visibleWithin(pageA, fromB, 15000)
    step('A sees B message after reload', { visible: aAfterReload })

    // 3) 在线状态：B 页面看 A 是否在线（Redis 共享在线集合 + 连接所在实例快照）。
    const headerB = await pageB.locator('.chat-header small').first().textContent().catch(() => null)
    step('B header presence text', { text: headerB })

    // 4) 同一实例内的 A2（第 3 个浏览器）能否实时同步？
    const browserA2 = await chromium.launch({ channel: 'msedge' })
    const contextA2 = await browserA2.newContext({ viewport: { width: 1440, height: 900 } })
    await login(contextA2, A_BASE, FIRST)
    const pageA2 = await contextA2.newPage()
    const wsA2 = []
    pageA2.on('websocket', (ws) => wsA2.push(ws.url()))
    await pageA2.goto(`${A_BASE}/messages`)
    await openChat(pageA2, SECOND.name)
    const fromA2 = `two-instance-A2-${Date.now()}`
    await send(pageA2, fromA2)
    const a2Self = await visibleWithin(pageA2, fromA2, 10000)
    const aLive2 = await visibleWithin(pageA, fromA2, 8000)
    step('A2 (same instance 8080) syncs to A', { self: a2Self, aLive: aLive2, wsA2 })

    await pageA.screenshot({ path: `${OUT}/two-instance-a.png` })
    await pageB.screenshot({ path: `${OUT}/two-instance-b.png` })

    results.wsA = wsA
    results.wsB = wsB
    results.wsA2 = wsA2
    results.summary = {
      crossInstance: { aSelf, bLive, bAfterReload, bSelf, aLive, aAfterReload, a2Self, aLive2 },
      headerB,
    }
    await browserA2.close()
  } finally {
    results.finishedAt = new Date().toISOString()
    writeFileSync(`${OUT}/two-instance-result.json`, JSON.stringify(results, null, 2), 'utf8')
    await browserA.close()
    await browserB.close()
  }
}

main().then(
  () => {
    console.log('DONE')
    process.exit(0)
  },
  (error) => {
    console.error('FAILED', error)
    results.error = String(error?.stack || error)
    writeFileSync(`${OUT}/two-instance-result.json`, JSON.stringify(results, null, 2), 'utf8')
    process.exit(1)
  },
)
