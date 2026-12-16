import { Client, ReconnectionTimeMode, type IMessage } from '@stomp/stompjs';
import { clearCsrf, getCsrfToken, request } from '../api/client';
import { ApiError } from '../api/errors';
import type { ChatMessage } from '../api/messages';
import { parseFrame, type AckFrame, type ChatEvent, type NakFrame, type Person } from './protocol';

export type LinkState = 'idle' | 'connecting' | 'online';

export interface ChatHandlers {
  /** 连接状态变化：用于界面上的“实时更新中/恢复中”提示。 */
  onState(state: LinkState): void;
  /** 四个订阅建立并发出 ready 之后回调；补拉同步必须等这里再执行。 */
  onConnected(): void;
  /** 收到完整消息正文（含对方展示信息，用于首次建立会话）。 */
  onMessage(message: ChatMessage, person?: Person): void;
  /** 服务端已提交数据库的业务 ACK。 */
  onAck(ack: AckFrame): void;
  /** 业务拒绝：调用方必须保留待发消息并按 retryable 决定是否重试。 */
  onNak(nak: NakFrame): void;
  /** 已读、好友、通知、在线状态等事件。 */
  onEvent(event: ChatEvent): void;
  /** 认证彻底失效（续期也失败），需要回到登录页。 */
  onExpired(): void;
  /** 角色已不可用（4403）：保持登录但停止该角色下的实时通道。 */
  onRoleRevoked(): void;
  /** 连接数超过本机上限被服务端淘汰（4429）：停止自动重连，避免六个页面互相挤掉。 */
  onEvicted(): void;
  /** 协议校验失败被丢弃的帧；仅用于诊断计数。 */
  onDropped(reason: string): void;
  /** 握手被反向代理当成普通 HTTP 处理（200 假升级）；reason 为 null 表示已恢复。 */
  onBlocked?(reason: string | null): void;
}

/** 站内消息实时通道。 */
export interface ChatLink {
  readonly state: LinkState;
  readonly connected: boolean;
  send(peerId: string, clientId: string, content: string): boolean;
  close(): Promise<void>;
}

/** 与后端 application.yml 的 realtime.presence-* 无关，仅约束客户端退避上限。 */
const MAX_BACKOFF = 15000;
const CHAT_ROLES = ['STUDENT', 'TEACHER'];
/** 服务端连接上限淘汰：本连接被关闭，停止重连。 */
const EVICTED = 4429;

/** 由页面地址推导 WebSocket 端点，开发环境走 Vite 代理，生产环境走同源反向代理。 */
export function socketUrl(): string {
  const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');
  if (/^https?:\/\//.test(base)) return base.replace(/^http/, 'ws') + '/ws';
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.host}${base}/ws`;
}

/** 握手前探测结论：upgrade=端点会升级为 WebSocket；blocked=被当成普通 HTTP 返回了 2xx/3xx。 */
export type UpgradeProbe = 'upgrade' | 'blocked' | 'unknown';

const PROBE_TIMEOUT = 5000;

/**
 * 握手前用一次普通 GET 探测 /ws 是否真的会被升级。
 *
 * <p>反向代理把 WebSocket 路径当静态资源或普通接口处理时，浏览器只拿到 HTTP 200 再断开，
 * stompjs 只能看到“连接失败”，看不出是代理配置问题；而真正的升级端点对不带 Upgrade 头的请求
 * 只会返回 4xx。因此 2xx/3xx 即可判定为“假连接”，4xx 说明端点存在、等待升级。</p>
 */
export async function probeUpgrade(url: string = socketUrl(), timeoutMs = PROBE_TIMEOUT): Promise<UpgradeProbe> {
  if (typeof fetch !== 'function') return 'unknown';
  const controller = typeof AbortController === 'function' ? new AbortController() : undefined;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : undefined;
  try {
    const response = await fetch(url, {
      method: 'GET',
      cache: 'no-store',
      redirect: 'manual',
      credentials: 'same-origin',
      signal: controller?.signal,
    });
    // 只把 2xx 当作“假连接”：3xx 可能是会话过期后的登录跳转，不能据此断定代理配置错误。
    if (response.status >= 200 && response.status < 300) return 'blocked';
    if ([400, 401, 403, 405, 426].includes(response.status)) return 'upgrade';
    return 'unknown';
  } catch {
    return 'unknown';
  } finally {
    if (timer) clearTimeout(timer);
  }
}

/**
 * 建立一条新的实时通道。
 *
 * <p>重连交给 stompjs 自带的 {@code reconnectDelay + ReconnectionTimeMode.EXPONENTIAL}：
 * 套接字异常断开时库内部会调用 {@code scheduleReconnect()} 重新建连，不会再出现
 * “对 ACTIVE 客户端调用 activate() 被忽略”的旧问题。4401/4403 需要先 {@code deactivate()}
 * 取消库内定时器，再续期/判断角色后重新 {@code activate()}。</p>
 *
 * <p>每次连接成功都会重新订阅四个个人队列，订阅建立后才 publish /app/chat.ready 并通知上层补拉，
 * 避免服务端推送早于订阅生效而丢失。</p>
 */
export function connectChat(handlers: ChatHandlers): ChatLink {
  let state: LinkState = 'idle';
  let closed = false;
  let recovering = false;
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  let connectFailures = 0;
  /** 已确认被代理拦截：此时不做注定失败的握手，改为周期性重新探测。 */
  let blocked = false;
  let probeTimer: ReturnType<typeof setTimeout> | undefined;

  const setState = (next: LinkState) => {
    if (state === next) return;
    state = next;
    handlers.onState(next);
  };

  const client = new Client({
    brokerURL: socketUrl(),
    reconnectDelay: 1000,
    maxReconnectDelay: MAX_BACKOFF,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    connectionTimeout: 10000,
    debug: () => undefined,
    beforeConnect: async () => {
      // 登录会轮换 CSRF 令牌，缓存里可能是旧会话的令牌；每次连接都以服务端最新令牌为准。
      clearCsrf();
      try {
        client.connectHeaders = { 'X-CSRF-Token': await getCsrfToken() };
      } catch {
        // CSRF 获取失败（离线/会话刚失效）：仍尝试连接，由服务端拒绝后走统一重试。
        clearCsrf();
        client.connectHeaders = {};
      }
    },
  });

  const subscribeAll = () => {
    client.subscribe('/user/queue/messages', (frame: IMessage) => {
      const inbound = parseFrameSafe(frame);
      if (inbound?.kind === 'message') handlers.onMessage(inbound.message, inbound.person);
      else if (inbound) handlers.onDropped(`消息队列收到 ${inbound.kind} 帧`);
    });
    client.subscribe('/user/queue/acks', (frame: IMessage) => {
      const inbound = parseFrameSafe(frame);
      if (inbound?.kind === 'ack') handlers.onAck(inbound.ack);
      else if (inbound?.kind === 'nak') handlers.onNak(inbound.nak);
      else if (inbound) handlers.onDropped(`确认队列收到 ${inbound.kind} 帧`);
    });
    client.subscribe('/user/queue/events', (frame: IMessage) => {
      const inbound = parseFrameSafe(frame);
      if (inbound?.kind === 'event') handlers.onEvent(inbound.event);
      else if (inbound) handlers.onDropped(`事件队列收到 ${inbound.kind} 帧`);
    });
    client.subscribe('/user/queue/presence', (frame: IMessage) => {
      const inbound = parseFrameSafe(frame);
      if (inbound?.kind === 'event') handlers.onEvent(inbound.event);
      else if (inbound) handlers.onDropped(`在线队列收到 ${inbound.kind} 帧`);
    });
  };

  const parseFrameSafe = (frame: IMessage) => {
    const inbound = parseFrame(frame.body);
    if (!inbound) handlers.onDropped('入站帧未通过协议校验');
    return inbound;
  };

  client.onConnect = () => {
    connectFailures = 0;
    if (blocked) {
      blocked = false;
      handlers.onBlocked?.(null);
    }
    setState('online');
    try {
      subscribeAll();
      client.publish({ destination: '/app/chat.ready', body: '{}', headers: { 'content-type': 'text/plain;charset=UTF-8' } });
      // ready 已发出、订阅已建立，此时补拉才不会与实时推送互相覆盖。
      handlers.onConnected();
    } catch {
      // 订阅异常（极少见）：关闭连接交给库内重连，保持与网络断线同一恢复路径。
      void client.deactivate();
    }
  };

  /** 4401/4403：服务端复核后关闭。先取消库内定时器，续期成功再重新激活。 */
  const recoverAuth = async (code: number) => {
    if (recovering || closed) return;
    recovering = true;
    setState('idle');
    await client.deactivate();
    if (closed) {
      recovering = false;
      return;
    }
    try {
      const me = (await request('/auth/me')) as { activeRole?: string } | null;
      if (code === 4403 && !CHAT_ROLES.includes(String(me?.activeRole))) {
        // 当前角色已无聊天权限：保持登录，但本角色不再反复重连；切换角色后由上层重新建立连接。
        closed = true;
        recovering = false;
        handlers.onRoleRevoked();
        return;
      }
      recovering = false;
      if (!closed) client.activate();
    } catch {
      recovered(false);
    }
  };

  const recovered = (ok: boolean) => {
    recovering = false;
    setState('idle');
    if (ok) client.activate();
    else {
      closed = true;
      handlers.onExpired();
    }
  };

  /** CONNECT/CSRF 失败：清掉缓存的 CSRF，延迟后重连（库内定时器可能已排上，双保险）。 */
  const retryConnect = () => {
    if (closed || recovering) return;
    clearCsrf();
    connectFailures += 1;
    const delay = Math.min(1000 * 2 ** Math.min(connectFailures, 4), MAX_BACKOFF);
    if (retryTimer) return;
    retryTimer = setTimeout(() => {
      retryTimer = undefined;
      if (closed) return;
      if (client.connected) return;
      void client.deactivate().finally(() => {
        if (!closed) client.activate();
      });
    }, delay);
  };

  /**
   * 握手前探测代理是否返回 HTTP 200 假升级：命中则停掉库内重连并上报，恢复后自动重连。
   *
   * <p>探测只是诊断：结论为 upgrade 或 unknown 时完全沿用原有重连策略，不改变建连时机。</p>
   */
  const detectFakeUpgrade = async () => {
    const probe = await probeUpgrade();
    if (closed || client.connected) return;
    if (probe !== 'blocked') {
      if (!blocked) return;
      blocked = false;
      handlers.onBlocked?.(null);
      if (!client.active) client.activate();
      return;
    }
    blocked = true;
    handlers.onBlocked?.('反向代理把 /ws 当普通 HTTP 返回 2xx/3xx，实时通道无法升级');
    setState('idle');
    await client.deactivate();
    if (closed || probeTimer) return;
    // 固定最长退避重探：配置修好后无需刷新页面即可恢复。
    probeTimer = setTimeout(() => {
      probeTimer = undefined;
      if (!closed) void detectFakeUpgrade();
    }, MAX_BACKOFF);
  };

  client.onWebSocketClose = (event) => {
    setState('idle');
    if (closed || recovering) return;
    if (event.code === EVICTED) {
      // 被更早建立的连接挤出上限：不重连，交给上层提示，否则多个页面会无限互挤。
      closed = true;
      void client.deactivate();
      handlers.onEvicted();
      return;
    }
    if (event.code === 4401 || event.code === 4403) {
      void recoverAuth(event.code);
    }
    // 其余断线（网络中断、服务重启、1006）由 stompjs scheduleReconnect 指数退避重连。
  };

  client.onStompError = () => {
    if (closed) return;
    setState('idle');
    retryConnect();
  };

  client.onDisconnect = () => setState('idle');

  const online = () => {
    if (closed || recovering) return;
    if (client.connected) return;
    // 已知被代理拦截时先重新探测，避免网络恢复后立刻再做一次注定失败的握手。
    if (blocked) {
      void detectFakeUpgrade();
      return;
    }
    // 网络恢复时若没有待执行的库内重连，主动激活一次；ACTIVE 时会被库安全忽略。
    if (!client.active) client.activate();
  };
  globalThis.addEventListener?.('online', online);

  setState('connecting');
  void client.activate();
  // 握手大概率会失败时（代理没转发 Upgrade），失败前先拿到明确的“假连接”结论，界面才能给出可执行的提示。
  void detectFakeUpgrade();

  return {
    get state() {
      return state;
    },
    get connected() {
      return client.connected;
    },
    send(peerId, clientId, content) {
      if (closed || !client.connected) return false;
      try {
        client.publish({
          destination: '/app/chat.send',
          body: JSON.stringify({ peerId, clientId, content }),
          headers: { 'content-type': 'text/plain;charset=UTF-8' },
        });
        return true;
      } catch {
        return false;
      }
    },
    async close() {
      closed = true;
      globalThis.removeEventListener?.('online', online);
      if (retryTimer) clearTimeout(retryTimer);
      retryTimer = undefined;
      if (probeTimer) clearTimeout(probeTimer);
      probeTimer = undefined;
      setState('idle');
      await client.deactivate();
    },
  };
}

/** 判断一个失败是否属于登录失效（401）；仅用于 REST 降级路径。 */
export function isAuthLoss(failure: unknown): boolean {
  return failure instanceof ApiError && failure.status === 401;
}

export type { AckFrame, ChatEvent, NakFrame, Person };
