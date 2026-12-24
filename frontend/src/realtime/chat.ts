import { Client, ReconnectionTimeMode, type IMessage } from '@stomp/stompjs';
import { clearCsrf, getCsrfToken, request } from '../api/client';
import { ApiError } from '../api/errors';
import type { ChatMessage, GroupMessage } from '../api/messages';
import { parseFrame, type AckFrame, type ChatEvent, type NakFrame, type Person } from './protocol';

export type LinkState = 'idle' | 'connecting' | 'online';

export interface ChatHandlers {
  /** 连接状态变化：用于界面上的“实时更新中/恢复中”提示。 */
  onState(state: LinkState): void;
  /** 四个订阅建立并发出 ready 之后回调；补拉同步必须等这里再执行。 */
  onConnected(): void;
  /** 收到完整消息正文（含对方展示信息，用于首次建立会话）。 */
  onMessage(message: ChatMessage, person?: Person): void;
  /** 收到群聊完整消息正文及群摘要；兼容未关心群聊的实现。 */
  onGroupMessage?(message: GroupMessage, group?: { id: string; name: string }): void;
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
  sendGroup(groupId: string, clientId: string, content: string): boolean;
  close(): Promise<void>;
}

/** 与后端 application.yml 的 realtime.presence-* 无关，仅约束客户端退避上限。 */
const MAX_BACKOFF = 15000;
const CHAT_ROLES = ['STUDENT', 'TEACHER'];
/** 服务端连接上限淘汰：本连接被关闭，停止重连。 */
const EVICTED = 4429;

/** 由页面地址推导 WebSocket 端点，开发环境走 Vite 代理，生产环境走同源反向代理。 */
// 【答辩】实时聊天前端入口：socketUrl() 拼 /api/v1/ws；probeUpgrade() 识别代理假连接；下面配置 10 秒心跳和 15 秒封顶退避重连。
// 步骤 1：由页面地址推导 WebSocket 地址：配了绝对地址就换成 ws/wss，否则同源拼接；https 页面必须用 wss。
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
  // fetch 只支持 http(s)：探测目标与 WebSocket 端点同路径，把协议换成 http(s) 再发普通 GET。
  // 步骤 2：fetch 不支持 ws 协议，把地址换成 http(s) 后对同一路径发一次普通 GET 做探测。
  const probeUrl = url.replace(/^ws:/, 'http:').replace(/^wss:/, 'https:');
  const controller = typeof AbortController === 'function' ? new AbortController() : undefined;

  // 步骤 3：探测最多等 5 秒，超时就放弃，别让诊断拖住后面的重连。
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : undefined;
  try {
    const response = await fetch(probeUrl, {
      method: 'GET',
      cache: 'no-store',
      redirect: 'manual',
      credentials: 'same-origin',
      signal: controller?.signal,
    });
    // 步骤 4：2xx 说明代理把 /ws 当普通接口返回了，判定为“假连接”；400/401/403/405/426 才说明端点存在、等着升级，其它按未知处理。
    // 只把 2xx 当作“假连接”：3xx 可能是会话过期后的登录跳转，不能据此断定代理配置错误。
    if (response.status >= 200 && response.status < 300) return 'blocked';
    if ([400, 401, 403, 405, 426].includes(response.status)) return 'upgrade';
    return 'unknown';
  } catch {
    // 步骤 5：网络错误、超时、被中断都返回 unknown：探测只用来给提示，不改变原来的重连策略。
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
// 步骤 6：建一条实时通道。下面这些局部变量记录“当前处在什么状态”，所有事件回调都靠改它们来协调。
export function connectChat(handlers: ChatHandlers): ChatLink {
  let state: LinkState = 'idle';
  let closed = false;
  let recovering = false;
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  let connectFailures = 0;
  /** 已确认被代理拦截：此时不做注定失败的握手，改为周期性重新探测。 */
  let blocked = false;
  let probeTimer: ReturnType<typeof setTimeout> | undefined;

  // 步骤 7：状态只在真的变化时才回调上层，避免界面被重复刷新。
  const setState = (next: LinkState) => {
    if (state === next) return;
    state = next;
    handlers.onState(next);
  };

  // 步骤 8：重连交给 stompjs 自带策略：首次等 1 秒，之后每次翻倍，最长 15 秒；心跳收发各 10 秒，CONNECT 最多等 10 秒。
  const client = new Client({
    brokerURL: socketUrl(),
    reconnectDelay: 1000,
    maxReconnectDelay: MAX_BACKOFF,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    connectionTimeout: 10000,
    debug: () => undefined,

    // 步骤 9：每次连接前清掉缓存的 CSRF 再重新取（登录会轮换令牌）；取不到也照常连，让服务端拒绝后走统一重试。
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

  // 步骤 10：订阅四个个人队列。每次重连成功都要重订一次——旧的订阅随旧连接一起失效了。
  const subscribeAll = () => {
    client.subscribe('/user/queue/messages', (frame: IMessage) => {
      const inbound = parseFrameSafe(frame);
      if (inbound?.kind === 'message') handlers.onMessage(inbound.message, inbound.person);
      else if (inbound?.kind === 'group-message') handlers.onGroupMessage?.(inbound.message, inbound.group);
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

  // 步骤 11：收到的帧先过协议校验，不合法就丢弃并上报计数，不让脏数据进业务。
  const parseFrameSafe = (frame: IMessage) => {
    const inbound = parseFrame(frame.body);
    if (!inbound) handlers.onDropped('入站帧未通过协议校验');
    return inbound;
  };

  // 步骤 12：连上后的固定顺序：清失败计数 → 订阅 → 发 ready → 通知上层补拉。顺序反了，服务端推送会早于订阅而丢失。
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
  // 步骤 13：4401/4403 是服务端复核后主动关的：先取消库内重连定时器，再问一次 /auth/me 判断是登录失效还是角色被撤，然后决定重连还是停掉。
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

  // 步骤 14：恢复结果落地：续期成功就重新激活；失败就彻底关闭并通知上层回登录页。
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
  // 步骤 15：CONNECT/CSRF 失败时自己排一次重连，延迟 = 1 秒 × 2^失败次数（次数最多算到 4），上限 15 秒。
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
  // 步骤 16：先探一次代理有没有把 /ws 当普通 HTTP 处理；判定被拦就停掉重连，每 15 秒重探一次，代理修好后不用刷新页面就能恢复。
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

  // 步骤 17：断线分类处理：4429 是被挤出连接上限（不重连）、4401/4403 走恢复流程、其它交给 stompjs 按指数退避重连。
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
    } else if (!client.connected && !blocked) {
      // 握手失败后才做代理探测：正常建连的页面不再额外发一次普通 GET /ws（会被网关记成 400）。
      void detectFakeUpgrade();
    }
    // 其余断线（网络中断、服务重启、1006）由 stompjs scheduleReconnect 指数退避重连。
  };

  // 步骤 18：收到 STOMP ERROR 帧（多半是 CONNECT 被拒）：清缓存并按退避重连。
  client.onStompError = () => {
    if (closed) return;
    setState('idle');
    retryConnect();
  };

  // 步骤 19：正常的断开帧：只把界面状态改回 idle。
  client.onDisconnect = () => setState('idle');

  // 步骤 20：浏览器网络恢复时补一次激活；库内重连已经排上的话，ACTIVE 状态下会被安全忽略，不会重复连。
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
  // 步骤 21：监听浏览器的网络恢复事件。
  globalThis.addEventListener?.('online', online);

  // 步骤 22：先告诉界面“正在连”，再真正激活；代理假升级的探测改在握手关闭回调里按需触发，避免每页都发一次普通 GET /ws。
  setState('connecting');
  void client.activate();

  return {
    get state() {
      return state;
    },
    get connected() {
      return client.connected;
    },
    // 步骤 23：没连上就直接返回 false，由上层把消息留在待发队列里排队；连上了才真正发 /app/chat.send。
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
    // 群聊与私聊共用同一入口，服务端按 groupId 分流到群聊业务链路。
    sendGroup(groupId, clientId, content) {
      if (closed || !client.connected) return false;
      try {
        client.publish({
          destination: '/app/chat.send',
          body: JSON.stringify({ groupId, clientId, content }),
          headers: { 'content-type': 'text/plain;charset=UTF-8' },
        });
        return true;
      } catch {
        return false;
      }
    },
    // 步骤 24：用户主动关闭：先标记 closed（之后所有回调都不再重连），再清定时器、停客户端。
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
// 步骤 25：REST 降级路径上判断是不是 401（登录失效）。
export function isAuthLoss(failure: unknown): boolean {
  return failure instanceof ApiError && failure.status === 401;
}

export type { AckFrame, ChatEvent, NakFrame, Person };
