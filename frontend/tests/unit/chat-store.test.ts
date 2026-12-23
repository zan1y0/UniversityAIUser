import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * 消息 Store 专项测试：去重/排序、摘要单调、首次会话展示名、已读游标与并发合并、
 * REST 与实时交错、ACK/NAK、REST 降级、退出/刷新/换账号的队列生命周期。
 */
const storage = new Map<string, string>()
vi.stubGlobal('sessionStorage', {
  getItem: (key: string) => storage.get(key) ?? null,
  setItem: (key: string, value: string) => void storage.set(key, value),
  removeItem: (key: string) => void storage.delete(key),
})
vi.stubGlobal('window', { dispatchEvent: vi.fn() })
const documentStub = {
  visibilityState: 'visible',
  hidden: false,
  addEventListener: vi.fn(),
  removeEventListener: vi.fn(),
  querySelector: () => null,
  createElement: () => ({ style: {}, setAttribute: () => {}, appendChild: () => {}, addEventListener: () => {} }),
  createTextNode: () => ({}),
}
vi.stubGlobal('document', documentStub)

const sendLink = vi.fn<(peer: string, clientId: string, content: string) => boolean>(() => true)
const closeLink = vi.fn(async () => {})
const restSend = vi.fn()
const restRead = vi.fn()
const restOverview = vi.fn(async () => ({}))
const restConversations = vi.fn(async () => ({ items: [] as unknown[] }))

vi.mock('../../src/realtime/chat', () => ({
  connectChat: vi.fn(() => ({ close: closeLink, send: sendLink })),
  isAuthLoss: (failure: unknown) =>
    Boolean(failure) &&
    (((failure as { status?: number }).status === 401) ||
      (failure as { code?: string }).code === 'UNAUTHENTICATED'),
}))

vi.mock('../../src/api/messages', () => ({
  messagesApi: { overview: restOverview, conversations: restConversations, send: restSend, readChat: restRead },
}))

type Message = {
  id: number
  senderId: string
  recipientId: string
  clientId: string
  content: string
  createdAt: string
}
type Conversation = {
  id: string
  displayName: string | null
  content: string
  createdAt: string
  lastId: number
  unread: number
}
type MessageStore = ReturnType<typeof import('../../src/stores/messages').useMessagesStore>

const STORE_KEY = 'kaoyan-chat-queue:u1'

let messages: MessageStore
let app: ReturnType<typeof import('../../src/stores/app').useAppStore>

beforeEach(async () => {
  storage.clear()
  sendLink.mockReset().mockReturnValue(true)
  closeLink.mockReset().mockResolvedValue(undefined)
  restSend.mockReset()
  restRead.mockReset().mockImplementation((_peer: string, id: number) => Promise.resolve({ lastReadId: id }))
  restOverview.mockReset().mockResolvedValue({})
  restConversations.mockReset().mockResolvedValue({ items: [] })
  vi.resetModules()
  setActivePinia(createPinia())
  messages = (await import('../../src/stores/messages')).useMessagesStore()
  app = (await import('../../src/stores/app')).useAppStore()
  app.user = { id: 'u1', displayName: '本人', activeRole: 'STUDENT' } as never
})

function start() {
  messages.start()
}

function message(id: number, senderId = 'peer', recipientId = 'u1', content = `c${id}`): Message {
  return {
    id,
    senderId,
    recipientId,
    clientId: `client-${id}`,
    content,
    createdAt: new Date(1_700_000_000_000 + id * 1000).toISOString(),
  }
}

function conversations(): Conversation[] {
  return messages.conversations as unknown as Conversation[]
}

describe('消息合并与未读', () => {
  it('首次消息创建会话并补齐对方展示信息', () => {
    start()
    expect(messages.__test.receive(message(10), { id: 'peer', displayName: '同学' } as never)).toBe(true)
    expect(conversations()).toHaveLength(1)
    expect(conversations()[0].id).toBe('peer')
    expect(conversations()[0].displayName).toBe('同学')
    expect(conversations()[0].lastId).toBe(10)
    expect(messages.unreadChats).toBe(1)
  })

  it('重复消息按 ID 去重且不重复累加未读', () => {
    start()
    messages.__test.receive(message(10))
    messages.__test.receive(message(10))
    expect(messages.unreadChats).toBe(1)
    expect(conversations()).toHaveLength(1)
  })

  it('旧消息不覆盖更新摘要，乱序到达后按 ID 排序', () => {
    start()
    messages.__test.receive(message(20, 'peer', 'u1', 'new'))
    messages.__test.receive(message(18, 'peer', 'u1', 'old'))
    expect(conversations()[0].content).toBe('new')
    expect(conversations()[0].lastId).toBe(20)
  })

  it('当前会话收到消息仍然计未读：已展示≠已读，清零由阅读游标决定', () => {
    start()
    messages.activePeer = 'peer'
    messages.__test.receive(message(5))
    expect(messages.unreadChats).toBe(1)
    documentStub.visibilityState = 'hidden'
    try {
      messages.__test.receive(message(6))
    } finally {
      documentStub.visibilityState = 'visible'
    }
    expect(messages.unreadChats).toBe(2)
  })

  it('本人其它设备已读按游标清除：ID 11 先到、阅读到 10 时 11 仍未读', () => {
    start()
    messages.__test.receive(message(10))
    messages.__test.receive(message(11))
    expect(messages.unreadChats).toBe(2)
    messages.__test.handleEvent({ type: 'read', peerId: 'peer', lastReadId: 10, readerId: 'u1' } as never)
    expect(messages.unreadChats).toBe(1)
    expect(conversations()[0].unread).toBe(1)
    messages.__test.handleEvent({ type: 'read', peerId: 'peer', lastReadId: 11, readerId: 'u1' } as never)
    expect(messages.unreadChats).toBe(0)
  })

  it('对方已读事件不会清零本地未读', () => {
    start()
    messages.__test.receive(message(5))
    messages.__test.handleEvent({ type: 'read', peerId: 'peer', lastReadId: 9, readerId: 'peer' } as never)
    expect(messages.unreadChats).toBe(1)
  })

  it('REST 会话摘要只接受更新的 lastId', () => {
    start()
    messages.__test.receive(message(20, 'peer', 'u1', 'live'))
    messages.__test.mergeFetched([
      { id: 'peer', displayName: null, content: 'stale', createdAt: '2023-01-01T00:00:00Z', lastId: 5, unread: 0 },
    ] as never)
    expect(conversations()[0].content).toBe('live')
    expect(conversations()[0].lastId).toBe(20)
  })

  it('删除好友后清除会话、待发消息并通知页面关闭聊天窗口', () => {
    start()
    messages.__test.receive(message(10))
    messages.send('peer', '还在输入')
    const removed = vi.fn()
    const off = messages.onFriendRemoved(removed)
    messages.__test.handleEvent({ type: 'friend', peerId: 'peer', action: 'removed' } as never)
    expect(conversations()).toHaveLength(0)
    expect(messages.queued).toHaveLength(0)
    expect(messages.unreadChats).toBe(0)
    expect(removed).toHaveBeenCalledWith('peer')
    expect(storage.has(STORE_KEY)).toBe(false)
    off()
  })

  it('刷新会话列表时服务端已删除的会话从本地移除', async () => {
    start()
    messages.__test.receive(message(10))
    expect(conversations()).toHaveLength(1)
    restConversations.mockResolvedValueOnce({ items: [] })
    await messages.refreshConversations()
    expect(conversations()).toHaveLength(0)
  })
})

describe('已读提交（markRead）', () => {
  it('不受未读数影响：会话未读被其它查询写 0 时仍推进游标并提交', async () => {
    start()
    messages.__test.receive(message(5))
    messages.__test.mergeFetched([
      { id: 'peer', displayName: '同学', content: 'c5', createdAt: message(5).createdAt, lastId: 5, unread: 0 },
    ] as never)
    // 服务端未读为 0 时旧实现会直接 return；现在按“已展示消息 ID”提交。
    await messages.markRead('peer', 5)
    expect(restRead).toHaveBeenCalledWith('peer', 5)
    expect(messages.unreadChats).toBe(0)
    expect(conversations()[0].unread).toBe(0)
  })

  it('游标单调：重复提交更低位置不会发请求，更高位置会', async () => {
    start()
    messages.__test.receive(message(8))
    await messages.markRead('peer', 8)
    await messages.markRead('peer', 8)
    await messages.markRead('peer', 6)
    expect(restRead).toHaveBeenCalledTimes(1)
    messages.__test.receive(message(12))
    await messages.markRead('peer', 12)
    expect(restRead).toHaveBeenLastCalledWith('peer', 12)
    expect(restRead).toHaveBeenCalledTimes(2)
  })

  it('同一会话并发提交合并：飞行中的请求完成后只补提交最大目标', async () => {
    start()
    messages.__test.receive(message(5))
    messages.__test.receive(message(9))
    let release!: (value: { lastReadId: number }) => void
    restRead.mockReturnValueOnce(new Promise((resolve) => (release = resolve)))
    const first = messages.markRead('peer', 5)
    const second = messages.markRead('peer', 9)
    expect(restRead).toHaveBeenCalledTimes(1)
    release({ lastReadId: 5 })
    await Promise.all([first, second])
    expect(restRead).toHaveBeenCalledTimes(2)
    expect(restRead).toHaveBeenLastCalledWith('peer', 9)
    expect(messages.unreadChats).toBe(0)
  })

  it('提交失败时保留目标但不自动重试，下一次展示可再提交', async () => {
    start()
    messages.__test.receive(message(4))
    restRead.mockRejectedValueOnce(new Error('网络中断'))
    await messages.markRead('peer', 4)
    expect(restRead).toHaveBeenCalledTimes(1)
    expect(conversations()[0].unread).toBe(1)
    await messages.markRead('peer', 4)
    expect(restRead).toHaveBeenCalledTimes(2)
    expect(messages.unreadChats).toBe(0)
  })
})

describe('REST 与实时事件交错', () => {
  it('查询期间收到新消息：旧查询不覆盖本地未读，并触发一次对账', async () => {
    start()
    vi.useFakeTimers()
    try {
      let release!: (value: { items: unknown[] }) => void
      restConversations.mockReturnValueOnce(new Promise((resolve) => (release = resolve)))
      const pending = messages.refreshConversations()
      // 查询发起后收到一条实时消息。
      messages.__test.receive(message(7))
      expect(messages.unreadChats).toBe(1)
      release({ items: [{ id: 'peer', displayName: '同学', content: 'c6', createdAt: message(6).createdAt, lastId: 6, unread: 0 }] })
      await pending
      expect(messages.unreadChats).toBe(1)
      expect(conversations()[0].unread).toBe(1)
      // 800ms 后重新对账。
      expect(restConversations).toHaveBeenCalledTimes(1)
      restConversations.mockResolvedValueOnce({ items: [] })
      vi.advanceTimersByTime(800)
      await Promise.resolve()
      expect(restConversations).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('概览的过期响应不会覆盖更新的通知/申请计数', async () => {
    start()
    let release!: (value: { unreadNotices: number; pendingRequests: number }) => void
    restOverview.mockReturnValueOnce(new Promise((resolve) => (release = resolve)))
    const slow = messages.refresh()
    restOverview.mockResolvedValueOnce({ unreadNotices: 2, pendingRequests: 1 })
    await messages.refresh()
    expect(messages.unreadNotices).toBe(2)
    expect(messages.pendingRequests).toBe(1)
    release({ unreadNotices: 99, pendingRequests: 99 })
    await slow
    expect(messages.unreadNotices).toBe(2)
    expect(messages.pendingRequests).toBe(1)
  })
})

describe('发送、ACK 与重试', () => {
  it('WebSocket 发送成功：ACK 带正文时移除待发并更新会话', () => {
    start()
    messages.send('peer', '你好')
    expect(sendLink).toHaveBeenCalledTimes(1)
    const queued = messages.queued[0]
    messages.__test.settle({
      type: 'ack',
      clientId: queued.clientId,
      messageId: 1,
      message: { ...message(1, 'u1', 'peer', '你好'), clientId: queued.clientId },
    } as never)
    expect(messages.queued).toHaveLength(0)
    expect(conversations()[0].content).toBe('你好')
  })

  it('NAK 保留待发消息并展示原因，不可重试错误不再自动重试', () => {
    start()
    messages.send('peer', '你好')
    const queued = messages.queued[0]
    messages.__test.settle({
      type: 'nak',
      clientId: queued.clientId,
      code: 'NOT_FRIENDS',
      message: '你们还不是好友',
      retryable: false,
    } as never)
    expect(messages.queued).toHaveLength(1)
    expect(messages.queued[0].state).toBe('failed')
    expect(messages.queued[0].error).toBe('你们还不是好友')
    messages.__test.retryFailed()
    expect(sendLink).toHaveBeenCalledTimes(1)
  })

  it('ACK 丢失正文时保留待发消息等待超时重试', () => {
    start()
    vi.useFakeTimers()
    try {
      messages.send('peer', '你好')
      const queued = messages.queued[0]
      messages.__test.settle({ type: 'ack', clientId: queued.clientId, messageId: 1 } as never)
      expect(messages.queued).toHaveLength(1)
      vi.advanceTimersByTime(12_000)
      expect(messages.queued[0].state).toBe('failed')
      expect(messages.queued[0].retryable).toBe(true)
    } finally {
      vi.useRealTimers()
    }
  })

  it('ACK 超时后原 clientId 重试', () => {
    start()
    vi.useFakeTimers()
    try {
      messages.send('peer', '你好')
      const queued = messages.queued[0]
      vi.advanceTimersByTime(12_000)
      expect(messages.queued[0].state).toBe('failed')
      messages.retry(queued.clientId)
      expect(sendLink).toHaveBeenLastCalledWith('peer', queued.clientId, '你好')
    } finally {
      vi.useRealTimers()
    }
  })

  it('WebSocket 不可用时退回 REST 并走同一接收逻辑', async () => {
    start()
    sendLink.mockReturnValue(false)
    restSend.mockImplementation((_peer: string, clientId: string) =>
      Promise.resolve({ ...message(2, 'u1', 'peer', '你好'), clientId }),
    )
    messages.send('peer', '你好')
    await vi.waitFor(() => expect(messages.queued).toHaveLength(0))
    expect(restSend).toHaveBeenCalledTimes(1)
  })

  it('REST 降级响应缺少消息时标记失败而不是永久停在发送中', async () => {
    start()
    sendLink.mockReturnValue(false)
    restSend.mockResolvedValue({})
    messages.send('peer', '你好')
    await vi.waitFor(() => expect(messages.queued[0]?.state).toBe('failed'))
    expect(messages.queued[0].retryable).toBe(true)
    expect(messages.queued[0].error).toContain('确认')
  })

  it('不同发送者的相同 clientId 不会误合并本地待发消息', () => {
    start()
    messages.send('peer', '你好')
    const queued = messages.queued[0]
    messages.__test.receive({ ...message(3, 'other', 'u1', '别人'), clientId: queued.clientId })
    expect(messages.queued).toHaveLength(1)
  })
})

describe('待发队列生命周期', () => {
  it('主动退出清除持久化队列：重新登录不会自动补发旧消息', () => {
    start()
    messages.send('peer', '旧消息')
    expect(storage.has(STORE_KEY)).toBe(true)
    messages.logout()
    expect(storage.has(STORE_KEY)).toBe(false)
    expect(messages.queued).toHaveLength(0)
    messages.start()
    expect(messages.queued).toHaveLength(0)
    expect(sendLink).toHaveBeenCalledTimes(1)
  })

  it('认证彻底失效同样清除持久化队列', () => {
    start()
    messages.send('peer', '旧消息')
    expect(storage.has(STORE_KEY)).toBe(true)
    messages.__test.expire()
    expect(storage.has(STORE_KEY)).toBe(false)
    expect(messages.queued).toHaveLength(0)
  })

  it('刷新页面恢复：未确认消息为可重试失败，保留原 clientId', () => {
    storage.set(
      STORE_KEY,
      JSON.stringify([
        { clientId: 'restored', peer: 'peer', content: '未确认', createdAt: Date.now(), state: 'sending' },
      ]),
    )
    start()
    expect(messages.queued).toHaveLength(1)
    expect(messages.queued[0].state).toBe('failed')
    expect(messages.queued[0].retryable).toBe(true)
  })

  it('同账号切换角色保留待发内容（stop+start 不清持久化队列）', () => {
    start()
    messages.send('peer', '切换前')
    expect(storage.has(STORE_KEY)).toBe(true)
    messages.stop()
    expect(storage.has(STORE_KEY)).toBe(true)
    messages.start()
    expect(messages.queued).toHaveLength(1)
    expect(messages.queued[0].content).toBe('切换前')
  })

  it('换账号后旧请求返回不污染新账号状态', async () => {
    start()
    sendLink.mockReturnValue(false)
    let resolve!: (value: Message) => void
    restSend.mockReturnValue(new Promise<Message>((r) => (resolve = r)))
    messages.send('peer', '旧账号')
    messages.stop()
    app.user = { id: 'u2', displayName: '另一个', activeRole: 'STUDENT' } as never
    messages.start()
    resolve(message(9, 'u1', 'peer', '旧账号'))
    await Promise.resolve()
    await Promise.resolve()
    expect(messages.conversations).toHaveLength(0)
    expect(messages.queued).toHaveLength(0)
  })

  it('退出后迟到的发送回调不会写回存储或重新入队', async () => {
    start()
    sendLink.mockReturnValue(false)
    let reject!: (reason: Error) => void
    restSend.mockReturnValue(new Promise((_r, r) => (reject = r)))
    messages.send('peer', '退出前')
    messages.logout()
    reject(new Error('晚到的失败'))
    await Promise.resolve()
    await Promise.resolve()
    expect(storage.has(STORE_KEY)).toBe(false)
    expect(messages.queued).toHaveLength(0)
  })
})

/** 服务端未读基数（REST 加载）与本地增量（实时消息）必须分开记账。 */
describe('服务端未读基数与查询乱序', () => {
  function snapshot(unread: number, lastId: number, id = 'peer'): Conversation {
    return { id, displayName: '同学', content: `c${lastId}`, createdAt: message(lastId).createdAt, lastId, unread }
  }

  it('REST 加载 8 条未读后读到最新：计数归零，不依赖本地消息 ID', async () => {
    start()
    messages.__test.mergeFetched([snapshot(8, 8)] as never)
    expect(messages.unreadChats).toBe(8)
    await messages.markRead('peer', 8)
    expect(restRead).toHaveBeenCalledWith('peer', 8)
    expect(messages.unreadChats).toBe(0)
    expect(conversations()[0].unread).toBe(0)
  })

  it('已读到 ID 10 后迟到的 ID 10 正文正常合并但不计未读，ID 11 才计', () => {
    start()
    messages.__test.receive(message(9))
    expect(messages.unreadChats).toBe(1)
    messages.__test.handleEvent({ type: 'read', peerId: 'peer', lastReadId: 10, readerId: 'u1' } as never)
    expect(messages.unreadChats).toBe(0)
    const hook = vi.fn()
    const stop = messages.onMessage(hook)
    expect(messages.__test.receive(message(10))).toBe(true)
    expect(hook).toHaveBeenCalledTimes(1)
    expect(messages.unreadChats).toBe(0)
    messages.__test.receive(message(11))
    expect(messages.unreadChats).toBe(1)
    stop()
  })

  it('REST 会话查询乱序返回：旧响应不得覆盖更新的计数', async () => {
    start()
    let releaseSlow!: (value: { items: unknown[] }) => void
    restConversations.mockReturnValueOnce(new Promise((resolve) => (releaseSlow = resolve)))
    const slow = messages.refreshConversations()
    restConversations.mockResolvedValueOnce({ items: [snapshot(5, 5)] })
    await messages.refreshConversations()
    expect(messages.unreadChats).toBe(5)
    releaseSlow({ items: [snapshot(9, 9)] })
    await slow
    expect(messages.unreadChats).toBe(5)
  })

  it('只读到基数中间时不猜测剩余未读，阅读成功后由对账纠正', async () => {
    start()
    vi.useFakeTimers()
    try {
      messages.__test.mergeFetched([snapshot(8, 8)] as never)
      await messages.markRead('peer', 5)
      restConversations.mockResolvedValueOnce({ items: [snapshot(3, 8)] })
      vi.advanceTimersByTime(800)
      await Promise.resolve()
      await Promise.resolve()
      expect(restConversations).toHaveBeenCalled()
      expect(messages.unreadChats).toBe(3)
    } finally {
      vi.useRealTimers()
    }
  })
})
