// RabbitMQ 中断-恢复自动对账验收：A=5173/8080，B=5174/8081，共享 H2(TCP) 与同一 RabbitMQ。
// 覆盖：单次中断双向补齐、超过一页、恢复期并发、连续两次中断、首次补拉失败重试、无重复气泡与顺序。
import { chromium } from 'playwright'
import { execSync } from 'node:child_process'
import { writeFileSync, mkdirSync } from 'node:fs'
import { randomUUID } from 'node:crypto'

const PASSWORD = process.env.LOCAL_STUDENT_PASSWORD || 'Local-Password-123456'
const FIRST = { id: '10000000-0000-4000-8000-000000000001', email: 'student@example.test', name: '本地联调同学' }
const SECOND = { id: '10000000-0000-4000-8000-000000000002', email: 'student2@example.test', name: '第二位本地联调同学' }
const A_BASE = 'http://127.0.0.1:5173'
const B_BASE = 'http://127.0.0.1:5174'
const CONTAINER = process.env.RABBITMQ_CONTAINER || 'rabbitmq'
const OUT = 'D:/STUDY/UniversityAIUser/.tmp'
mkdirSync(OUT, { recursive: true })

const run = Date.now().toString(36)
const results = { startedAt: new Date().toISOString(), run, steps: [], assertions: [] }
const step = (name, detail) => {
  results.steps.push({ name, at: Date.now(), detail })
  console.log(`[step] ${name}${detail === undefined ? '' : ' :: ' + JSON.stringify(detail)}`)
}
const check = (label, ok, detail) => {
  results.assertions.push({ label, ok, detail })
  if (!ok) console.log(`[FAIL] ${label} :: ${JSON.stringify(detail)}`)
  else console.log(`[ok] ${label}`)
  return ok
}
const require_ = (label, ok, detail) => {
  if (!check(label, ok, detail)) throw new Error(`assertion failed: ${label} ${JSON.stringify(detail ?? '')}`)
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const docker = (args) => execSync(`docker ${args}`, { cwd: 'D:/STUDY/UniversityAIUser', timeout: 180000, stdio: ['ignore', 'pipe', 'pipe'] }).toString().trim()

async function waitFor(label, fn, ms, interval = 250) {
  const deadline = Date.now() + ms
  let last
  while (Date.now() < deadline) {
    try {
      last = await fn()
      if (last) return last
    } catch (error) {
      last = String(error)
    }
    await sleep(interval)
  }
  return false
}

async function login(context, base, account) {
  const csrf = (await (await context.request.get(`${base}/api/v1/session/csrf`)).json()).data.token
  const response = await context.request.post(`${base}/api/v1/auth/login`, {
    headers: { 'X-CSRF-Token': csrf },
    data: { email: account.email, password: PASSWORD },
  })
  if (!response.ok()) throw new Error(`login ${account.email} failed: ${response.status()} ${await response.text()}`)
}

async function tokens(context, base) {
  return (await (await context.request.get(`${base}/api/v1/session/csrf`)).json()).data.token
}

async function ensureFriends(contextA, contextB) {
  const tokenA = await tokens(contextA, A_BASE)
  const apply = await contextA.request.post(`${A_BASE}/api/v1/messages/requests`, {
    headers: { 'X-CSRF-Token': tokenA },
    data: { userId: SECOND.id },
  })
  const body = await apply.text()
  if (apply.status() !== 200 && !body.includes('已经是好友')) throw new Error('friend apply failed: ' + body)
  const tokenB = await tokens(contextB, B_BASE)
  const requests = await (await contextB.request.get(`${B_BASE}/api/v1/messages/requests`)).json()
  const row = (requests.data.items || []).find((item) => item.senderId === FIRST.id)
  if (row) {
    await contextB.request.post(`${B_BASE}/api/v1/messages/requests/${row.id}/respond`, {
      headers: { 'X-CSRF-Token': tokenB },
      data: { accept: true },
    })
  }
}

async function openChat(page, name) {
  const composer = page.locator('textarea[aria-label="消息内容"]')
  if (await composer.isVisible().catch(() => false)) return
  await page.getByRole('button', { name: '通讯录', exact: true }).click()
  const row = page.locator('.contact-row', { hasText: name }).first()
  await row.waitFor({ timeout: 30000 })
  await row.click()
  await composer.waitFor({ timeout: 30000 })
}

async function sendByUi(page, text) {
  await page.locator('textarea[aria-label="消息内容"]').fill(text)
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await waitFor(`ui send ${text} committed`, async () => {
    const bubbles = await page.locator('.chat-message .bubble', { hasText: text }).count()
    return bubbles > 0
  }, 15000)
}

async function sendByApi(context, base, peerId, text) {
  const csrf = await tokens(context, base)
  const response = await context.request.post(`${base}/api/v1/messages/chats/${peerId}`, {
    headers: { 'X-CSRF-Token': csrf },
    data: { clientId: randomUUID(), content: text },
  })
  if (!response.ok()) throw new Error(`api send failed: ${response.status()} ${await response.text()}`)
}

async function historyHas(context, base, peerId, text) {
  const history = await (await context.request.get(`${base}/api/v1/messages/chats/${peerId}?limit=100`)).json()
  return (history.data?.items || []).some((item) => item.content === text)
}

const countBubbles = (page, prefix) => page.locator('.chat-message .bubble', { hasText: prefix }).count()

// 本轮 run 后缀让历史轮次同前缀消息不计入断言（数据库跨轮次累积）。
const countRun = (page, tag) =>
  page.locator('.chat-message .bubble').filter({ hasText: tag }).filter({ hasText: run }).count()

async function bubbleTexts(page) {
  return page.locator('.chat-message .bubble').allTextContents()
}

async function overview(context, base) {
  return (await (await context.request.get(`${base}/api/v1/messages/overview`)).json()).data
}

async function atBottom(page) {
  await page.locator('.chat-stream').evaluate((el) => {
    el.scrollTop = el.scrollHeight
  })
  await sleep(300)
}

async function main() {
  const originalPs = docker(`ps --filter name=${CONTAINER} --format "{{.Names}} {{.Status}}"`)
  step('docker original state', { originalPs })
  if (!originalPs.includes(CONTAINER)) docker(`start ${CONTAINER}`)
  await sleep(3000)

  const browserA = await chromium.launch({ channel: 'msedge' })
  const browserB = await chromium.launch({ channel: 'msedge' })
  const contextA = await browserA.newContext({ viewport: { width: 1440, height: 900 } })
  const contextB = await browserB.newContext({ viewport: { width: 1440, height: 900 } })
  const pageA = await contextA.newPage()
  const pageB = await contextB.newPage()
  const socketUrls = { a: [], b: [] }
  const frames = { a: [], b: [] }
  const capture = (page, bag) =>
    page.on('websocket', (ws) => {
      bag.urls.push(ws.url())
      ws.on('framereceived', (frame) => {
        const payload = typeof frame.payload === 'string' ? frame.payload : frame.payload.toString()
        if (payload.includes('sync') || payload.includes('"message"') || payload.includes('mq-recovered')) bag.frames.push(payload.slice(0, 600))
      })
    })
  capture(pageA, { urls: socketUrls.a, frames: frames.a })
  capture(pageB, { urls: socketUrls.b, frames: frames.b })
  pageA.on('console', (m) => { if (m.type() === 'error') step('console A', { text: m.text().slice(0, 240) }) })
  pageB.on('console', (m) => { if (m.type() === 'error') step('console B', { text: m.text().slice(0, 240) }) })

  try {
    await login(contextA, A_BASE, FIRST)
    await login(contextB, B_BASE, SECOND)
    await ensureFriends(contextA, contextB)

    await pageA.goto(`${A_BASE}/messages`)
    await pageB.goto(`${B_BASE}/messages`)
    await openChat(pageA, SECOND.name)
    await openChat(pageB, FIRST.name)
    const railA = await pageA.locator('.rail-bottom').getAttribute('title')
    const railB = await pageB.locator('.rail-bottom').getAttribute('title')
    require_('两个实例的 WebSocket 均在线', /实时/.test(railA || '') && /实时/.test(railB || ''), { railA, railB, socketUrls })
    await atBottom(pageA)
    await atBottom(pageB)

    // 0) 基线：MQ 正常时跨实例实时到达
    const baseA = `mqrec-base-A-${run}`
    await sendByUi(pageA, baseA)
    require_('基线 A→B 实时到达', await waitFor('base A→B', async () => (await countBubbles(pageB, baseA)) === 1, 15000), { baseA })
    const baseB = `mqrec-base-B-${run}`
    await sendByUi(pageB, baseB)
    require_('基线 B→A 实时到达', await waitFor('base B→A', async () => (await countBubbles(pageA, baseB)) === 1, 15000), { baseB })

    // 1) 单次中断：双向发送入库，恢复后不刷新自动补齐
    const p1a = [1, 2, 3].map((i) => `mqrec-p1a-${i}-${run}`)
    const p1b = [1, 2, 3].map((i) => `mqrec-p1b-${i}-${run}`)
    docker(`stop ${CONTAINER}`)
    step('rabbitmq stopped (scenario 1)')
    await sleep(2500)
    for (const text of p1a) await sendByApi(contextA, A_BASE, SECOND.id, text)
    for (const text of p1b) await sendByApi(contextB, B_BASE, FIRST.id, text)
    const committedA = []
    const committedB = []
    for (const text of p1a) committedA.push(await historyHas(contextA, A_BASE, SECOND.id, text))
    for (const text of p1b) committedB.push(await historyHas(contextB, B_BASE, FIRST.id, text))
    require_('故障期间 A→B 消息已入库', committedA.every(Boolean), { committedA })
    require_('故障期间 B→A 消息已入库', committedB.every(Boolean), { committedB })
    await sleep(2000)
    check('故障期间跨实例正文未推送（预期缺失）', (await countRun(pageB, 'mqrec-p1a-')) === 0 && (await countRun(pageA, 'mqrec-p1b-')) === 0)

    const recoveredAt = Date.now()
    docker(`start ${CONTAINER}`)
    step('rabbitmq started (scenario 1)')
    const bGotA = await waitFor('recovery A→B', async () => (await countRun(pageB, 'mqrec-p1a-')) === 3, 60000)
    const aGotB = await waitFor('recovery B→A', async () => (await countRun(pageA, 'mqrec-p1b-')) === 3, 60000)
    const recoveryMs = Date.now() - recoveredAt
    require_('恢复后 B 不刷新自动补齐 A 的 3 条', bGotA === true, { recoveryMs })
    require_('恢复后 A 不刷新自动补齐 B 的 3 条', aGotB === true, { recoveryMs })
    step('recovery latency (ms)', { recoveryMs })
    for (const text of p1a) require_(`B 无重复气泡 ${text}`, (await countBubbles(pageB, text)) === 1)
    for (const text of p1b) require_(`A 无重复气泡 ${text}`, (await countBubbles(pageA, text)) === 1)
    const conversationsB = (await (await contextB.request.get(`${B_BASE}/api/v1/messages/conversations`)).json()).data.items || []
    const topB = conversationsB.find((item) => item.id === FIRST.id)
    // B 是这一段最后发言的一方，因此 B 端会话摘要应为 B 自己最后发出的 p1b-3。
    check('B 会话摘要已更新为最新一条（会话列表数据源）', topB?.content === p1b[p1b.length - 1], { topB })
    const unreadZero = await waitFor('unread zero', async () => (await overview(contextB, B_BASE)).unreadChats === 0, 10000)
    require_('B 主页概览未读归零（当前会话已读）', unreadZero === true, await overview(contextB, B_BASE))

    // 2) 超过一页：35 条离线消息，恢复后分页补齐
    const p2 = Array.from({ length: 35 }, (_, i) => `mqrec-p2-${String(i + 1).padStart(2, '0')}-${run}`)
    docker(`stop ${CONTAINER}`)
    await sleep(2000)
    for (const text of p2) await sendByApi(contextA, A_BASE, SECOND.id, text)
    docker(`start ${CONTAINER}`)
    step('rabbitmq restarted (scenario 2, 35 msgs)')
    const p2Arrived = await waitFor('recovery 35', async () => (await countRun(pageB, 'mqrec-p2-')) === p2.length, 120000)
    const p2Diagnostics = {
      count: await countRun(pageB, 'mqrec-p2-'),
      syncFrames: frames.b.filter((f) => f.includes('mq-recovered')).slice(-3),
      recentFrames: frames.b.slice(-3),
      panel: await pageB.locator('.messenger').getAttribute('class'),
    }
    require_('恢复后 B 自动补齐超过一页的 35 条', p2Arrived === true, p2Diagnostics)
    const pageTexts = (await bubbleTexts(pageB)).filter((t) => t.includes('mqrec-p2-') && t.includes(run))
    check('35 条顺序正确', pageTexts.length === p2.length && pageTexts.every((t, i) => t.includes(p2[i])), { first: pageTexts[0], last: pageTexts[pageTexts.length - 1], length: pageTexts.length })

    // 3) 恢复期间并发发送
    const p3 = [`mqrec-p3-a-${run}`, `mqrec-p3-b-${run}`]
    docker(`stop ${CONTAINER}`)
    await sleep(2000)
    for (const text of p3) await sendByApi(contextA, A_BASE, SECOND.id, text)
    docker(`start ${CONTAINER}`)
    const concurrent = `mqrec-p3-concurrent-${run}`
    await sendByUi(pageA, concurrent)
    step('rabbitmq restarted (scenario 3, concurrent send)')
    const p3Arrived = await waitFor('recovery concurrent', async () => (await countRun(pageB, 'mqrec-p3-')) === 3, 90000)
    require_('恢复期间并发发送全部到达且不重复', p3Arrived === true, { count: await countRun(pageB, 'mqrec-p3-'), concurrent })

    // 4) 连续两次中断
    const p4 = [`mqrec-p4-first-${run}`, `mqrec-p4-second-${run}`]
    docker(`stop ${CONTAINER}`)
    await sleep(2000)
    await sendByApi(contextA, A_BASE, SECOND.id, p4[0])
    docker(`start ${CONTAINER}`)
    const p4First = await waitFor('recovery p4 first', async () => (await countBubbles(pageB, p4[0])) === 1, 60000)
    docker(`stop ${CONTAINER}`)
    await sleep(2000)
    await sendByApi(contextA, A_BASE, SECOND.id, p4[1])
    docker(`start ${CONTAINER}`)
    const p4Second = await waitFor('recovery p4 second', async () => (await countBubbles(pageB, p4[1])) === 1, 60000)
    require_('连续两次中断都能各自恢复补齐', p4First === true && p4Second === true, { p4First, p4Second })

    // 5) 恢复补拉首次失败后的重试
    const p5 = `mqrec-p5-retry-${run}`
    docker(`stop ${CONTAINER}`)
    await sleep(2000)
    await sendByApi(contextA, A_BASE, SECOND.id, p5)
    let failedPulls = 0
    let succeededPulls = 0
    const route = async (routeHandler) => {
      const url = routeHandler.request().url()
      if (url.includes('/api/v1/messages/conversations')) {
        if (failedPulls === 0) {
          failedPulls += 1
          await routeHandler.fulfill({ status: 503, contentType: 'application/json', body: JSON.stringify({ code: 'SERVICE_UNAVAILABLE', message: '注入失败' }) })
          return
        }
        succeededPulls += 1
      }
      await routeHandler.continue()
    }
    await contextB.route('**/api/v1/messages/conversations*', route)
    docker(`start ${CONTAINER}`)
    step('rabbitmq restarted (scenario 5, first pull fails)')
    const p5Arrived = await waitFor('recovery retry', async () => (await countBubbles(pageB, p5)) === 1, 60000)
    await contextB.unroute('**/api/v1/messages/conversations*', route)
    require_('首次补拉失败后自动重试最终一致', p5Arrived === true, { failedPulls, succeededPulls })

    // 全局：无重复气泡
    const duplicates = []
    for (const text of [...p1a, ...p1b, ...p2, ...p3, p4[0], p4[1], p5]) {
      const count = await countBubbles(pageB, text)
      if (!text.startsWith('mqrec-p1b-') && count > 1) duplicates.push({ text, count })
    }
    check('整轮无重复气泡', duplicates.length === 0, { duplicates, duplicateCount: duplicates.length })

    await pageA.screenshot({ path: `${OUT}/mq-recovery-a.png` })
    await pageB.screenshot({ path: `${OUT}/mq-recovery-b.png` })
    results.summary = { recoveryMs, totalBubblesA: (await bubbleTexts(pageA)).length, totalBubblesB: (await bubbleTexts(pageB)).length }
  } finally {
    results.finishedAt = new Date().toISOString()
    results.dockerFinal = docker(`ps --filter name=${CONTAINER} --format "{{.Names}} {{.Status}}"`)
    writeFileSync(`${OUT}/mq-recovery-result.json`, JSON.stringify(results, null, 2), 'utf8')
    await browserA.close()
    await browserB.close()
  }
}

main().then(
  () => {
    console.log('DONE')
    process.exit(0)
  },
  async (error) => {
    console.error('FAILED', error)
    results.error = String(error?.stack || error)
    try {
      docker(`start ${CONTAINER}`)
    } catch {}
    writeFileSync(`${OUT}/mq-recovery-result.json`, JSON.stringify(results, null, 2), 'utf8')
    process.exit(1)
  },
)
