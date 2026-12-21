import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * 聊天连接模块专项测试：自动重连配置、4401 续期、4403 角色处理、
 * CONNECT/CSRF 失败恢复、主动关闭后不再重连、订阅先于同步。
 */
vi.stubGlobal('location', { protocol: 'http:', host: '127.0.0.1:5173' })
vi.stubGlobal('window', { addEventListener: vi.fn(), removeEventListener: vi.fn() })

const getCsrfToken = vi.fn(async () => 'csrf-1')
const clearCsrf = vi.fn()
const request = vi.fn(async (_path: string) => ({ id: 'u1', activeRole: 'STUDENT' }))

vi.mock('../../src/api/client', () => ({ getCsrfToken, clearCsrf, request }))

type Frame = { body: string }
type Handler = (frame: Frame) => void

class FakeClient {
  static instances: FakeClient[] = []
  config: Record<string, unknown>
  connected = false
  active = false
  connectHeaders: Record<string, string> = {}
  subscriptions: { destination: string; handler: Handler }[] = []
  published: { destination: string; body: string }[] = []
  onConnect?: () => void
  onStompError?: () => void
  onWebSocketClose?: (event: { code: number }) => void
  onDisconnect?: () => void
  activate = vi.fn(() => {
    this.active = true
  })
  deactivate = vi.fn(async () => {
    this.active = false
    this.connected = false
  })
  subscribe = vi.fn((destination: string, handler: Handler) => {
    this.subscriptions.push({ destination, handler })
    return { unsubscribe: vi.fn() }
  })
  publish = vi.fn((message: { destination: string; body: string }) => {
    this.published.push(message)
  })
  constructor(config: Record<string, unknown>) {
    this.config = config
    FakeClient.instances.push(this)
  }
}

vi.mock('@stomp/stompjs', () => ({
  Client: FakeClient,
  ReconnectionTimeMode: { LINEAR: 'LINEAR', EXPONENTIAL: 'EXPONENTIAL' },
}))

const handlers = () => ({
  onState: vi.fn(),
  onConnected: vi.fn(),
  onMessage: vi.fn(),
  onAck: vi.fn(),
  onNak: vi.fn(),
  onEvent: vi.fn(),
  onExpired: vi.fn(),
  onRoleRevoked: vi.fn(),
  onEvicted: vi.fn(),
  onDropped: vi.fn(),
  onBlocked: vi.fn(),
})

let connectChat: typeof import('../../src/realtime/chat').connectChat
let last: FakeClient
/** 默认让探测请求得到真实升级端点的 4xx 响应，避免影响无关用例。 */
let fetchMock: ReturnType<typeof vi.fn>

beforeEach(async () => {
  FakeClient.instances = []
  getCsrfToken.mockReset().mockResolvedValue('csrf-1')
  clearCsrf.mockReset()
  request.mockReset().mockResolvedValue({ id: 'u1', activeRole: 'STUDENT' })
  fetchMock = vi.fn(async () => ({ status: 401 }))
  vi.stubGlobal('fetch', fetchMock)
  vi.resetModules()
  vi.useFakeTimers()
  connectChat = (await import('../../src/realtime/chat')).connectChat
})

function connect(h = handlers()) {
  const link = connectChat(h as never)
  last = FakeClient.instances[FakeClient.instances.length - 1]
  return { link, h }
}

function online() {
  last.connected = true
  last.onConnect?.()
}

describe('连接与自动重连', () => {
  it('使用 stompjs 指数退避自动重连，而不是手动 activate 已 ACTIVE 的客户端', () => {
    const { link } = connect()
    expect(last.config.reconnectDelay).toBeGreaterThanOrEqual(1000)
    expect(last.config.reconnectTimeMode).toBe('EXPONENTIAL')
    expect(last.config.maxReconnectDelay).toBe(15000)
    expect(last.activate).toHaveBeenCalledTimes(1)
    link.close()
  })

  it('每次连接成功先订阅四个个人队列、再发 ready、最后通知上层同步', () => {
    const { h } = connect()
    online()
    expect(last.subscriptions.map((item) => item.destination)).toEqual([
      '/user/queue/messages',
      '/user/queue/acks',
      '/user/queue/events',
      '/user/queue/presence',
    ])
    expect(last.published[0].destination).toBe('/app/chat.ready')
    const readyIndex = last.published.findIndex((item) => item.destination === '/app/chat.ready')
    expect(readyIndex).toBeGreaterThanOrEqual(0)
    expect(h.onConnected).toHaveBeenCalledTimes(1)
  })

  it('CONNECT 头携带 CSRF，握手复用浏览器 Cookie 而非 Token URL', async () => {
    connect()
    await (last.config.beforeConnect as (() => Promise<void>) | undefined)?.()
    expect(last.connectHeaders['X-CSRF-Token']).toBe('csrf-1')
  })

  it('4401 先取消库内重连，再续期成功后重新激活', async () => {
    const { h } = connect()
    online()
    last.onWebSocketClose?.({ code: 4401 })
    await vi.advanceTimersByTimeAsync(0)
    expect(last.deactivate).toHaveBeenCalled()
    expect(request).toHaveBeenCalledWith('/auth/me')
    expect(last.activate).toHaveBeenCalledTimes(2)
    expect(h.onExpired).not.toHaveBeenCalled()
  })

  it('4401 续期失败（401）才回到登录，不再重建连接', async () => {
    const { h } = connect()
    online()
    request.mockRejectedValue(Object.assign(new Error('401'), { status: 401 }))
    last.onWebSocketClose?.({ code: 4401 })
    await vi.advanceTimersByTimeAsync(0)
    await vi.advanceTimersByTimeAsync(0)
    expect(h.onExpired).toHaveBeenCalledTimes(1)
    expect(last.activate).toHaveBeenCalledTimes(1)
  })

  it('4403 且角色已失去聊天权限时停止该角色连接，但保持登录', async () => {
    const { h } = connect()
    online()
    request.mockResolvedValue({ id: 'u1', activeRole: 'ADMIN' })
    last.onWebSocketClose?.({ code: 4403 })
    await vi.advanceTimersByTimeAsync(0)
    expect(h.onRoleRevoked).toHaveBeenCalledTimes(1)
    expect(h.onExpired).not.toHaveBeenCalled()
    expect(last.activate).toHaveBeenCalledTimes(1)
  })

  it('4403 但角色仍可聊天（权限版本变化）时继续恢复连接', async () => {
    const { h } = connect()
    online()
    last.onWebSocketClose?.({ code: 4403 })
    await vi.advanceTimersByTimeAsync(0)
    expect(h.onRoleRevoked).not.toHaveBeenCalled()
    expect(last.activate).toHaveBeenCalledTimes(2)
  })

  it('CONNECT/CSRF 失败会清缓存并退避重连，而不是永久卡死', async () => {
    connect()
    last.onStompError?.()
    expect(clearCsrf).toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(2100)
    expect(last.deactivate).toHaveBeenCalled()
    expect(last.activate).toHaveBeenCalledTimes(2)
  })

  it('4429 连接被上限淘汰：停止自动重连，避免多个页面互相挤掉', async () => {
    const { link, h } = connect()
    online()
    last.onWebSocketClose?.({ code: 4429 })
    await vi.advanceTimersByTimeAsync(0)
    expect(h.onEvicted).toHaveBeenCalledTimes(1)
    expect(last.deactivate).toHaveBeenCalled()
    // 淘汰后不再续期、不再重建连接，发送也直接返回 false。
    await vi.advanceTimersByTimeAsync(60000)
    expect(request).not.toHaveBeenCalled()
    expect(last.activate).toHaveBeenCalledTimes(1)
    expect(link.send('peer', 'client-1', '你好')).toBe(false)
    expect(h.onExpired).not.toHaveBeenCalled()
  })

  it('主动关闭后旧定时器不会再拉起连接', async () => {
    const { link } = connect()
    last.onStompError?.()
    await link.close()
    await vi.advanceTimersByTimeAsync(60000)
    expect(last.activate).toHaveBeenCalledTimes(1)
  })

  it('断线时交给库内退避，不重复手动 activate', () => {
    const { h } = connect()
    online()
    last.onWebSocketClose?.({ code: 1006 })
    expect(last.activate).toHaveBeenCalledTimes(1)
    expect(h.onExpired).not.toHaveBeenCalled()
  })

  it('未连接时发送返回 false，连接后载荷只包含 peerId/clientId/content', () => {
    const { link } = connect()
    expect(link.send('peer', 'client-1', '你好')).toBe(false)
    online()
    expect(link.send('peer', 'client-1', '你好')).toBe(true)
    const frame = last.published.find((item) => item.destination === '/app/chat.send')
    expect(JSON.parse(frame!.body)).toEqual({ peerId: 'peer', clientId: 'client-1', content: '你好' })
  })

  it('代理返回 200 假升级时停止重连并上报，恢复为真实端点后自动重连', async () => {
    fetchMock.mockResolvedValue({ status: 200 })
    const { link, h } = connect()
    // 正常建连阶段不应额外发普通 GET /ws 探测请求。
    expect(fetchMock).not.toHaveBeenCalled()
    last.onWebSocketClose?.({ code: 1006 })
    await vi.advanceTimersByTimeAsync(0)

    expect(h.onBlocked).toHaveBeenCalledWith(expect.stringContaining('反向代理'))
    expect(last.deactivate).toHaveBeenCalled()
    // 已知被拦截后不再做注定失败的握手，只在退避周期后重新探测。
    await vi.advanceTimersByTimeAsync(15000)
    expect(last.activate).toHaveBeenCalledTimes(1)

    fetchMock.mockResolvedValue({ status: 400 })
    await vi.advanceTimersByTimeAsync(15000)
    expect(h.onBlocked).toHaveBeenLastCalledWith(null)
    expect(last.activate).toHaveBeenCalledTimes(2)
    link.close()
  })

  it('探测请求不可用时不影响原有重连策略', async () => {
    fetchMock.mockRejectedValue(new Error('network'))
    const { h } = connect()
    last.onWebSocketClose?.({ code: 1006 })
    await vi.advanceTimersByTimeAsync(0)
    expect(last.activate).toHaveBeenCalledTimes(1)
    expect(h.onBlocked).not.toHaveBeenCalled()
  })

  it('probeUpgrade 按状态码区分假升级、真实端点与未知', async () => {
    const { probeUpgrade } = await import('../../src/realtime/chat')
    fetchMock.mockResolvedValue({ status: 200 })
    expect(await probeUpgrade('ws://127.0.0.1/api/v1/ws')).toBe('blocked')
    fetchMock.mockResolvedValue({ status: 302 })
    expect(await probeUpgrade('ws://127.0.0.1/api/v1/ws')).toBe('unknown')
    fetchMock.mockResolvedValue({ status: 426 })
    expect(await probeUpgrade('ws://127.0.0.1/api/v1/ws')).toBe('upgrade')
    fetchMock.mockRejectedValue(new Error('timeout'))
    expect(await probeUpgrade('ws://127.0.0.1/api/v1/ws')).toBe('unknown')
  })
})
