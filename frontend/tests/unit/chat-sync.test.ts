import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * MQ 恢复同步的前端行为：多条 sync 信号合并成一次补拉、补拉失败要重试、
 * 恢复期间不得因为信号堆积而查询风暴，账号切换后旧请求不再继续。
 */
const storage = new Map<string, string>()
vi.stubGlobal('sessionStorage', {
  getItem: (key: string) => storage.get(key) ?? null,
  setItem: (key: string, value: string) => void storage.set(key, value),
  removeItem: (key: string) => void storage.delete(key),
})
vi.stubGlobal('window', { dispatchEvent: vi.fn() })
vi.stubGlobal('document', {
  visibilityState: 'visible',
  hidden: false,
  addEventListener: vi.fn(),
  removeEventListener: vi.fn(),
  querySelector: () => null,
  createElement: () => ({ style: {}, setAttribute: () => {}, appendChild: () => {}, addEventListener: () => {} }),
  createTextNode: () => ({}),
})

const restOverview = vi.fn()
const restConversations = vi.fn()

vi.mock('../../src/realtime/chat', () => ({
  connectChat: vi.fn(() => ({ close: vi.fn(async () => {}), send: vi.fn(() => true) })),
  isAuthLoss: () => false,
}))

vi.mock('../../src/api/messages', () => ({
  messagesApi: {
    overview: restOverview,
    conversations: restConversations,
    send: vi.fn(),
    readChat: vi.fn(async (_peer: string, id: number) => ({ lastReadId: id })),
  },
}))

type MessageStore = ReturnType<typeof import('../../src/stores/messages').useMessagesStore>

let messages: MessageStore
let app: ReturnType<typeof import('../../src/stores/app').useAppStore>

beforeEach(async () => {
  storage.clear()
  restOverview.mockReset().mockResolvedValue({ unreadNotices: 0, pendingRequests: 0 })
  restConversations.mockReset().mockResolvedValue({ items: [] })
  vi.resetModules()
  setActivePinia(createPinia())
  messages = (await import('../../src/stores/messages')).useMessagesStore()
  app = (await import('../../src/stores/app')).useAppStore()
  app.user = { id: 'u1', displayName: '本人', activeRole: 'STUDENT' } as never
})

afterEach(() => {
  vi.useRealTimers()
  messages.stop()
})

describe('MQ 恢复同步补拉', () => {
  it('短时间内多条 sync 合并成一次补拉', async () => {
    vi.useFakeTimers()
    messages.start()
    await vi.advanceTimersByTimeAsync(0)
    restConversations.mockClear()
    restOverview.mockClear()

    messages.__test.handleEvent({ type: 'sync' })
    messages.__test.handleEvent({ type: 'sync' })
    messages.__test.handleEvent({ type: 'sync' })
    expect(restConversations).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(400)
    expect(restConversations).toHaveBeenCalledTimes(1)
    expect(restOverview).toHaveBeenCalledTimes(1)
  })

  it('补拉失败后自动重试并最终成功', async () => {
    vi.useFakeTimers()
    restConversations
      .mockRejectedValueOnce(new Error('network down'))
      .mockResolvedValueOnce({ items: [] })
    messages.start()
    await vi.advanceTimersByTimeAsync(0)
    restConversations.mockClear()
    restOverview.mockClear()

    messages.__test.handleEvent({ type: 'sync' })
    await vi.advanceTimersByTimeAsync(400)
    expect(restConversations).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(2000)
    expect(restConversations).toHaveBeenCalledTimes(2)
    expect(restOverview).toHaveBeenCalledTimes(2)
  })

  it('恢复同步只触发一次页面钩子（按批合并）', async () => {
    vi.useFakeTimers()
    messages.start()
    await vi.advanceTimersByTimeAsync(0)
    const hook = vi.fn()
    const off = messages.onSync(hook)

    messages.__test.handleEvent({ type: 'sync' })
    messages.__test.handleEvent({ type: 'sync' })
    await vi.advanceTimersByTimeAsync(400)
    expect(hook).toHaveBeenCalledTimes(1)
    off()
  })

  it('退出登录后到达的 sync 不再发起补拉', async () => {
    vi.useFakeTimers()
    messages.start()
    await vi.advanceTimersByTimeAsync(0)
    messages.stop()
    restConversations.mockClear()
    restOverview.mockClear()

    messages.__test.handleEvent({ type: 'sync' })
    await vi.advanceTimersByTimeAsync(2000)
    expect(restConversations).not.toHaveBeenCalled()
    expect(restOverview).not.toHaveBeenCalled()
  })
})
