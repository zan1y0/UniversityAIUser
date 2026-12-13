import { expect, test, type BrowserContext, type Page } from '@playwright/test'

/**
 * 双账号真实浏览器验收：
 * 1. 浏览器侧使用 Cookie + HttpOnly AUTH_TOKEN + X-CSRF-Token 完成登录，WebSocket 握手与 CONNECT 复用同一会话。
 * 2. A 在页面上发送正文后，B 不刷新页面即可看到正文（STOMP 推送，而不是 changed + 查询）。
 * 3. A 的第二个浏览器上下文（同账号多设备）同步看到自己发送的正文。
 * 4. B 回复后 A 与 A 的第二个上下文同时看到正文。
 */
// 双上下文实时聊天验收在桌面视口执行；移动端聊天布局由既有 tests/e2e/messages.spec.ts 覆盖。
test.skip(({ isMobile }) => isMobile, '移动端视口不适用双上下文实时聊天验收');

const API = '/api/v1'
const PASSWORD = process.env.LOCAL_STUDENT_PASSWORD || 'Local-Password-123456'
const FIRST = '10000000-0000-4000-8000-000000000001'
const SECOND = '10000000-0000-4000-8000-000000000002'
const ACCOUNTS = {
  first: { email: 'student@example.test', name: '本地联调同学' },
  second: { email: 'student2@example.test', name: '第二位本地联调同学' },
}

interface Envelope<T = unknown> {
  code: string
  message: string
  data: T
}

async function csrf(context: BrowserContext): Promise<string> {
  const response = await context.request.get(`${API}/session/csrf`)
  expect(response.ok(), `session/csrf failed: ${await response.text()}`).toBeTruthy()
  const body = (await response.json()) as Envelope<Record<string, string>>
  const token = body.data?.token ?? body.data?.csrf
  expect(token, 'session/csrf 响应缺少令牌').toBeTruthy()
  return token
}

async function login(context: BrowserContext, email: string): Promise<void> {
  const token = await csrf(context)
  const response = await context.request.post(`${API}/auth/login`, {
    headers: { 'X-CSRF-Token': token },
    data: { email, password: PASSWORD },
  })
  expect(response.ok(), `login ${email} failed: ${await response.text()}`).toBeTruthy()
}

type StoredSession = Awaited<ReturnType<BrowserContext['storageState']>>
let shared: Promise<{ first: StoredSession; second: StoredSession }> | undefined

/**
 * 每个测试都重新登录会触发后端登录限流（同一来源 60 秒内 10 次）。
 * 这里每个账号只登录一次并复用 Cookie 存储态，测试之间仍然相互独立（各自新上下文）。
 */
async function sharedSessions(browser: import('@playwright/test').Browser) {
  if (!shared) {
    shared = (async () => {
      const first = await browser.newContext()
      const second = await browser.newContext()
      try {
        await login(first, ACCOUNTS.first.email)
        await login(second, ACCOUNTS.second.email)
        return { first: await first.storageState(), second: await second.storageState() }
      } finally {
        await first.close()
        await second.close()
      }
    })()
  }
  return shared
}

async function signedIn(browser: import('@playwright/test').Browser, account: 'first' | 'second'): Promise<BrowserContext> {
  const sessions = await sharedSessions(browser)
  return browser.newContext({ storageState: sessions[account] })
}

async function apiJson(context: BrowserContext, path: string, init?: { method?: 'GET' | 'POST'; data?: unknown; headers?: Record<string, string> }) {
  const response =
    init?.method === 'POST' ? await context.request.post(`${API}${path}`, { data: (init?.data ?? undefined) as never, headers: init?.headers }) : await context.request.get(`${API}${path}`)
  const body = (await response.json()) as Envelope<unknown>
  expect(response.ok(), `${path} failed: ${JSON.stringify(body)}`).toBeTruthy()
  return body.data
}

async function rows(context: BrowserContext, path: string): Promise<Array<Record<string, unknown>>> {
  const data = (await apiJson(context, path)) as unknown
  if (Array.isArray(data)) return data as Array<Record<string, unknown>>
  const items = (data as { items?: unknown })?.items
  return Array.isArray(items) ? (items as Array<Record<string, unknown>>) : []
}

async function ensureFriendship(a: BrowserContext, b: BrowserContext): Promise<void> {
  const friends = await rows(a, '/messages/friends')
  if (friends.some((row) => row.id === SECOND || row.userId === SECOND)) return
  const csrfA = await csrf(a)
  const applied = await a.request.post(`${API}/messages/requests`, {
    headers: { 'X-CSRF-Token': csrfA },
    data: { userId: SECOND, greeting: 'e2e 验收请求' },
  })
  expect(applied.ok(), `apply failed: ${await applied.text()}`).toBeTruthy()
  const requests = await rows(b, '/messages/requests')
  const pending = requests.find(
    (row) => row.senderId === FIRST && row.recipientId === SECOND && (row.status ?? 'pending') === 'pending',
  )
  expect(pending, '未找到待处理的好友申请').toBeTruthy()
  const csrfB = await csrf(b)
  const accepted = await b.request.post(`${API}/messages/requests/${String(pending!.id)}/respond`, {
    headers: { 'X-CSRF-Token': csrfB },
    data: { accept: true },
  })
  expect(accepted.ok(), `respond failed: ${await accepted.text()}`).toBeTruthy()
}

async function openMessages(context: BrowserContext): Promise<Page> {
  const page = await context.newPage()
  await page.goto('/messages')
  await expect(page.locator('text=我的 ID')).toBeVisible({ timeout: 20000 })
  return page
}

async function openChat(page: Page, peerName: string): Promise<void> {
  // 新好友还没有聊天记录时，最近聊天为空；先切到通讯录从好友列表发起会话。
  await page.locator('button[aria-label="通讯录"]').click()
  const row = page.locator('.contact-row', { hasText: peerName }).first()
  await expect(row).toBeVisible({ timeout: 20000 })
  await row.click()
  await expect(page.locator('textarea[aria-label="消息内容"]')).toBeVisible({ timeout: 10000 })
}

async function send(page: Page, content: string): Promise<void> {
  const input = page.locator('textarea[aria-label="消息内容"]')
  await input.fill(content)
  await page.locator('button.green-button', { hasText: '发送' }).click()
}

async function expectBubble(page: Page, content: string): Promise<void> {
  await expect(page.locator('.chat-message .bubble', { hasText: content }).first()).toBeVisible({ timeout: 20000 })
}

test('双账号通过浏览器 Cookie/CSRF 建立 WebSocket 并实时收发正文', async ({ browser }) => {
  test.setTimeout(180000)
  const contextA = await signedIn(browser, 'first')
  const contextB = await signedIn(browser, 'second')
  const contextA2 = await signedIn(browser, 'first')
  const stamp = Date.now()
  const fromA = `e2e-A-${stamp}-${Math.random().toString(16).slice(2, 8)}`
  const fromB = `e2e-B-${stamp}-${Math.random().toString(16).slice(2, 8)}`

  try {
    await ensureFriendship(contextA, contextB)

    const pageA = await openMessages(contextA)
    const pageB = await openMessages(contextB)
    const pageA2 = await openMessages(contextA2)
    await openChat(pageA, ACCOUNTS.second.name)
    await openChat(pageB, ACCOUNTS.first.name)
    await openChat(pageA2, ACCOUNTS.second.name)

    // A 发送：B 不刷新即可收到正文；A 的第二设备同步看到自己的消息。
    await send(pageA, fromA)
    await expectBubble(pageB, fromA)
    await expectBubble(pageA2, fromA)

    // B 回复：A 的两台设备都实时看到。
    await send(pageB, fromB)
    await expectBubble(pageA, fromB)
    await expectBubble(pageA2, fromB)

    // 收发的正文不依赖全量刷新：会话列表同步更新摘要文本。
    await pageA.locator('button[aria-label="聊天"]').click()
    await expect(pageA.locator('.contact-row', { hasText: ACCOUNTS.second.name }).first()).toContainText(fromB)
  } finally {
    await contextA.close()
    await contextB.close()
    await contextA2.close()
  }
})

test('传输层断线后自动重连并恢复实时通道', async ({ browser }) => {
  test.setTimeout(180000)
  const contextA = await signedIn(browser, 'first')
  const contextB = await signedIn(browser, 'second')
  // 以真实 WebSocket 实例为断言对象：Vite HMR 自己也会建连，因此只捕获 /api/v1/ws。
  await trackChatSockets(contextA)
  const fromA = `e2e-reconnect-${Date.now()}-${Math.random().toString(16).slice(2, 8)}`
  try {
    await ensureFriendship(contextA, contextB)
    const pageA = await openMessages(contextA)
    const pageB = await openMessages(contextB)
    await openChat(pageA, ACCOUNTS.second.name)
    await openChat(pageB, ACCOUNTS.first.name)

    await expect(pageA.locator('.rail-bottom')).toHaveAttribute('title', /消息实时更新中/, { timeout: 20000 })
    const chatSocketCount = () =>
      pageA.evaluate(() => (window as unknown as { __chatSockets: WebSocket[] }).__chatSockets.length)
    const initialSockets = await chatSocketCount()
    expect(initialSockets).toBeGreaterThanOrEqual(1)

    // 模拟传输层断线：关闭已建立的聊天连接（等价于网络中断/服务端断开）。
    await pageA.evaluate(() => {
      for (const socket of (window as unknown as { __chatSockets: WebSocket[] }).__chatSockets) {
        socket.close()
      }
    })

    // 自动重连：不刷新页面，客户端必须真正创建一条新的 WebSocket。
    await expect.poll(chatSocketCount, { timeout: 40000 }).toBeGreaterThan(initialSockets)
    await expect(pageA.locator('.rail-bottom')).toHaveAttribute('title', /消息实时更新中/, { timeout: 40000 })

    // 重连后的正文仍直达对端。
    await send(pageA, fromA)
    await expectBubble(pageB, fromA)
  } finally {
    await contextA.close()
    await contextB.close()
  }
})
async function trackChatSockets(context: BrowserContext): Promise<void> {
  // 只记录 /api/v1/ws 的实例：Vite HMR 也会建立自己的 WebSocket，混在一起会误关闭开发服务器连接。
  await context.addInitScript(() => {
    const Native = window.WebSocket;
    const sockets: WebSocket[] = [];
    (window as unknown as { __chatSockets: WebSocket[] }).__chatSockets = sockets;
    class Tracked extends Native {
      constructor(url: string | URL, protocols?: string | string[]) {
        super(url, protocols);
        if (String(url).includes('/api/v1/ws')) sockets.push(this);
      }
    }
    (window as unknown as { WebSocket: typeof WebSocket }).WebSocket = Tracked as typeof WebSocket;
  });
}

async function closeChatSockets(page: Page): Promise<void> {
  await page.evaluate(() => {
    for (const socket of (window as unknown as { __chatSockets?: WebSocket[] }).__chatSockets ?? []) socket.close();
  });
}

/** 查询某个账号对指定对方的未读会话数（服务端事实，而非界面推断）。 */
async function unreadOf(context: BrowserContext, peerId: string): Promise<number> {
  const list = await rows(context, '/messages/conversations');
  const row = list.find((item) => item.id === peerId);
  return row ? Number(row.unread ?? 0) : 0;
}

async function seedMessages(context: BrowserContext, peerId: string, seed: string, count: number): Promise<void> {
  const token = await csrf(context);
  for (let index = 0; index < count; index++) {
    await apiJson(context, `/messages/chats/${peerId}`, {
      method: 'POST',
      headers: { 'X-CSRF-Token': token },
      data: { clientId: crypto.randomUUID(), content: `${seed}-${index}` },
    });
  }
}

test('已读只在真正展示时推进：贴底自动已读，向上翻阅不误读', async ({ browser }) => {
  test.setTimeout(240000);
  const contextA = await signedIn(browser, 'first');
  const contextB = await signedIn(browser, 'second');
  const seed = `e2e-read-${Date.now()}`;
  try {
    await ensureFriendship(contextA, contextB);
    // 预置足够历史，保证聊天区可滚动（向上翻阅不贴底）。
    await seedMessages(contextA, SECOND, `${seed}-seed`, 20);
    const pageA = await openMessages(contextA);
    const pageB = await openMessages(contextB);
    await openChat(pageA, ACCOUNTS.second.name);
    await openChat(pageB, ACCOUNTS.first.name);

    // 贴底收到新消息：自动展示 + 推进服务端阅读位置 + 对端看到“已读”。
    const bottom = `${seed}-bottom`;
    await send(pageA, bottom);
    await expectBubble(pageB, bottom);
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 30000 }).toBe(0);
    await expect(pageA.locator('.chat-message', { hasText: bottom }).locator('.receipt')).toHaveText('已读', { timeout: 30000 });

    // 向上翻阅：新消息到达也不能算已读。
    await pageB.locator('.chat-stream').evaluate((element) => element.scrollTo({ top: 0 }));
    await expect.poll(() => pageB.locator('.chat-stream').evaluate((element) => element.scrollTop), { timeout: 10000 }).toBeLessThan(80);
    const scrolled = `${seed}-scrolled`;
    await send(pageA, scrolled);
    await expectBubble(pageB, scrolled);
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 20000 }).toBeGreaterThan(0);
    await expect(pageA.locator('.chat-message', { hasText: scrolled }).locator('.receipt')).toHaveText('已发送');

    // 回到底部后才推进阅读位置。
    await pageB.locator('.chat-stream').evaluate((element) => element.scrollTo({ top: element.scrollHeight }));
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 30000 }).toBe(0);
    await expect(pageA.locator('.chat-message', { hasText: scrolled }).locator('.receipt')).toHaveText('已读', { timeout: 30000 });
  } finally {
    await contextA.close();
    await contextB.close();
  }
});

test('多设备阅读：一台设备打开会话并读完后，另一台设备的未读实时清除', async ({ browser }) => {
  test.setTimeout(240000);
  const contextA = await signedIn(browser, 'first');
  const contextA2 = await signedIn(browser, 'first');
  const contextB = await signedIn(browser, 'second');
  const seed = `e2e-multi-read-${Date.now()}`;
  try {
    await ensureFriendship(contextA, contextB);
    const pageA = await openMessages(contextA);
    const pageA2 = await openMessages(contextA2);
    const pageB = await openMessages(contextB);
    await openChat(pageB, ACCOUNTS.first.name);

    const content = `${seed}-hi`;
    await send(pageB, content);
    // A 的两个设备都出现未读角标（此时都还没打开该会话）。
    await expect.poll(() => unreadOf(contextA, SECOND), { timeout: 30000 }).toBe(1);
    await expect(pageA.locator('.rail-dot').first()).toBeVisible({ timeout: 30000 });

    // 第二台设备打开并读完：服务端阅读位置推进，第一台设备的未读被实时清除。
    await openChat(pageA2, ACCOUNTS.second.name);
    await expectBubble(pageA2, content);
    await expect.poll(() => unreadOf(contextA, SECOND), { timeout: 30000 }).toBe(0);
    await expect(pageA.locator('.rail-dot')).toHaveCount(0, { timeout: 30000 });
  } finally {
    await contextA.close();
    await contextA2.close();
    await contextB.close();
  }
});

async function postMessage(context: BrowserContext, peerId: string, clientId: string, content: string): Promise<void> {
  const token = await csrf(context);
  await apiJson(context, `/messages/chats/${peerId}`, {
    method: 'POST',
    headers: { 'X-CSRF-Token': token },
    data: { clientId, content },
  });
}

test('不同发送者复用同一 clientId 时两条正文都展示', async ({ browser }) => {
  test.setTimeout(180000);
  const contextA = await signedIn(browser, 'first');
  const contextB = await signedIn(browser, 'second');
  const clientId = crypto.randomUUID();
  const stamp = Date.now();
  const fromA = `e2e-dup-a-${stamp}`;
  const fromB = `e2e-dup-b-${stamp}`;
  try {
    await ensureFriendship(contextA, contextB);
    const pageA = await openMessages(contextA);
    await openChat(pageA, ACCOUNTS.second.name);

    // 数据库幂等约束是 (sender_id, client_id)：A、B 用同一 clientId 各发一条，都是合法消息。
    // 页面通过实时帧收到两条：旧实现按裸 clientId 去重会丢掉第二条。
    await postMessage(contextA, SECOND, clientId, fromA);
    await postMessage(contextB, FIRST, clientId, fromB);
    await expectBubble(pageA, fromA);
    await expectBubble(pageA, fromB);
    await expect(pageA.locator('.chat-message .bubble', { hasText: fromA })).toHaveCount(1);
    await expect(pageA.locator('.chat-message .bubble', { hasText: fromB })).toHaveCount(1);

    // 同一发送者用原 clientId 重试：服务端幂等返回原消息，页面不能重复展示。
    await postMessage(contextB, FIRST, clientId, fromB);
    await expect(pageA.locator('.chat-message .bubble', { hasText: fromB })).toHaveCount(1, { timeout: 15000 });
  } finally {
    await contextA.close();
    await contextB.close();
  }
});

test('历史未读按服务端基数加载，读到最新一条后归零', async ({ browser }) => {
  test.setTimeout(240000);
  const contextA = await signedIn(browser, 'first');
  const contextB = await signedIn(browser, 'second');
  const seed = `e2e-base-${Date.now()}`;
  try {
    await ensureFriendship(contextA, contextB);
    // 其他用例可能已经留下未读，这里只断言「基数 + 8」，避免依赖用例执行顺序。
    const base = await unreadOf(contextB, FIRST);
    // A 预置 8 条历史未读：B 还没打开会话，未读基数只来自 REST 会话列表。
    await seedMessages(contextA, SECOND, `${seed}-base`, 8);
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 30000 }).toBe(base + 8);

    const pageA = await openMessages(contextA);
    const pageB = await openMessages(contextB);
    // B 打开会话：本地只有 REST 基数，没有对应消息 ID；贴底展示后必须归零（精确则本地清零，不精确则由对账纠正）。
    await openChat(pageB, ACCOUNTS.first.name);
    await expectBubble(pageB, `${seed}-base-7`);
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 30000 }).toBe(0);
    await expect(pageB.locator('.rail-dot')).toHaveCount(0, { timeout: 30000 });

    // A 侧看到 8 条历史全部已读。
    await openChat(pageA, ACCOUNTS.second.name);
    await expect(pageA.locator('.chat-message', { hasText: `${seed}-base-7` }).locator('.receipt')).toHaveText('已读', {
      timeout: 30000,
    });
  } finally {
    await contextA.close();
    await contextB.close();
  }
});

test('断网期间消息不丢：恢复后补拉超过一页并展示最新正文', async ({ browser }) => {
  test.setTimeout(240000);
  const contextA = await signedIn(browser, 'first');
  const contextB = await signedIn(browser, 'second');
  await trackChatSockets(contextB);
  const seed = `e2e-offline-${Date.now()}`;
  try {
    await ensureFriendship(contextA, contextB);
    const pageA = await openMessages(contextA);
    const pageB = await openMessages(contextB);
    await openChat(pageA, ACCOUNTS.second.name);
    await openChat(pageB, ACCOUNTS.first.name);
    await expect(pageB.locator('.rail-bottom')).toHaveAttribute('title', /消息实时更新中/, { timeout: 20000 });

    // 真实断网 + 关闭已建立的套接字（浏览器不会立即补齐已有连接的断开事件）。
    await contextB.setOffline(true);
    await closeChatSockets(pageB);
    await expect(pageB.locator('.rail-bottom')).not.toHaveAttribute('title', /消息实时更新中/, { timeout: 60000 });

    // 离线期间超过一页（30 条）的新消息。
    await seedMessages(contextA, SECOND, `${seed}-off`, 40);

    await contextB.setOffline(false);
    await expect(pageB.locator('.rail-bottom')).toHaveAttribute('title', /消息实时更新中/, { timeout: 90000 });
    // 恢复后按数据库 ID 补拉多页：最早与最新一条都能看到。
    await expect(pageB.locator('.chat-stream')).toContainText(`${seed}-off-0`, { timeout: 90000 });
    await expect(pageB.locator('.chat-stream')).toContainText(`${seed}-off-39`, { timeout: 90000 });
    // 补拉后贴底展示：未读基数与本地增量必须一致归零，而不是靠轮询猜数字。
    await expect.poll(() => unreadOf(contextB, FIRST), { timeout: 60000 }).toBe(0);
  } finally {
    await contextA.close();
    await contextB.close();
  }
});

test('退出登录撤销令牌后连接被关闭并回到登录页', async ({ browser }) => {
  test.setTimeout(180000)
  const context = await browser.newContext()
  try {
    await login(context, ACCOUNTS.first.email)
    const page = await openMessages(context)
    await expect(page.locator('.rail-bottom')).toHaveAttribute('title', /消息实时更新中/, { timeout: 20000 })

    // 与页面里点击“退出”调用同一接口：撤销数据库令牌会话。
    const token = await csrf(context)
    const logout = await context.request.post(`${API}/auth/logout`, {
      headers: { 'X-CSRF-Token': token },
    })
    expect(logout.ok(), `logout failed: ${await logout.text()}`).toBeTruthy()

    // 连接复核发现令牌失效后关闭连接（4401），前端清理会话并回到登录页。
    await expect(page).toHaveURL(/\/login/, { timeout: 60000 })
  } finally {
    await context.close()
  }
})