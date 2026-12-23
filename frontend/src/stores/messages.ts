import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { ApiError } from '../api/errors';
import {
  messagesApi,
  type ChatMessage,
  type Conversation,
  type GroupConversation,
  type GroupMessage,
} from '../api/messages';
import { connectChat, isAuthLoss, type ChatLink, type LinkState } from '../realtime/chat';
import {
  advanceCursor,
  emptyLedger,
  findQueued,
  isRetryableCode,
  ledgerClear,
  ledgerReceive,
  ledgerSnapshot,
  ledgerTotal,
  mergeFetched as mergeFetchedState,
  mergeMessage,
  peerPerson,
  QUEUED_TTL,
  restoreQueued,
  type Queued,
  type UnreadLedger,
} from '../realtime/chat-state';
import type { AckFrame, ChatEvent, NakFrame, Person } from '../realtime/protocol';
import { removeSessionValue, saveSessionValue, sessionValue } from '../domain/session-storage';
import { useAppStore } from './app';

export type { Queued };

const ACK_TIMEOUT = 12000;
/** REST 查询期间发生过本地变化时，只触发一次合并对账，避免实时聊天时反复风暴。 */
const RECONCILE_DELAY = 800;
/** 同步信号合并窗口：MQ 恢复或跨实例广播可能瞬时来多条，只补拉一次。 */
const SYNC_DEBOUNCE = 250;
/** 补拉失败的重试基数：1s、2s、3s，最多三次，之后交给页面分页兜底。 */
const SYNC_RETRY_BASE = 1000;
const SYNC_MAX_RETRIES = 3;

export const useMessagesStore = defineStore('messages', () => {
  const unreadNotices = ref(0),
    pendingRequests = ref(0);
  const revision = ref(0);
  const status = ref<LinkState>('idle');
  const roleRevoked = ref(false);
  const evicted = ref(false);
  /** 握手被反向代理当成普通 HTTP 处理时的说明；空串表示未探测到假连接。 */
  const linkBlocked = ref('');
  const droppedFrames = ref(0);
  const connections = ref(0);
  const online = ref<Record<string, boolean>>({});
  const conversations = ref<Conversation[]>([]);
  const groups = ref<GroupConversation[]>([]);
  const queued = ref<Queued[]>([]);
  const activePeer = ref<string | null>(null);
  const activeGroup = ref<string | null>(null);
  const connected = computed(() => status.value === 'online');
  /** 全局未读会话数由私聊与群聊会话列表共同推导。 */
  const unreadChats = computed(
    () =>
      conversations.value.reduce((sum, item) => sum + (item.unread || 0), 0) +
      groups.value.reduce((sum, item) => sum + (item.unread || 0), 0),
  );

  /** 长期持有的消息 ID 集合：去重必须跨 REST 查询与实时推送共享。 */
  const seen = new Set<number>();
  /** 群聊消息 ID 集合；群消息来自独立自增表，与私聊 ID 分开去重。 */
  const groupSeen = new Set<number>();
  /** 群聊本地变更序号与查询序号：防止过期 REST 未读数覆盖刚收到的实时消息。 */
  let groupMutationSeq = 0;
  let groupQuerySeq = 0;
  let appliedGroupQueries = 0;
  const groupMutated = new Map<string, number>();
  const groupMessageHooks = new Set<
    (message: GroupMessage, group?: { id: string; name: string }) => void
  >();
  /** 本人已确认的阅读游标（对方 ID → 数据库中最后已读的消息 ID），只增不减。 */
  const ownCursor = new Map<string, number>();
  /** 未读账本：服务端基数与本地实时增量分开记录，见 chat-state 的 UnreadLedger。 */
  const ledger: UnreadLedger = emptyLedger();
  /** 对方阅读游标（对方在聊天中读到了哪一条），乱序事件只增不减。 */
  const peerCursor = new Map<string, number>();
  /** 全局变更序号：标识“本地状态被修改过”，用于丢弃过时的 REST 未读数。 */
  let mutationSeq = 0;
  const peerMutation = new Map<string, number>();
  /** 会话查询序号：先发后到的旧响应不能覆盖新响应写入的状态。 */
  let conversationSeq = 0;
  let appliedConversations = 0;
  /** 待提交的阅读目标：同一会话只提交一次，提交期间更高目标合并为下一轮。 */
  const pendingRead = new Map<string, number>();
  const inFlightRead = new Map<string, Promise<void>>();
  let reconcileTimer: ReturnType<typeof setTimeout> | undefined;
  let syncTimer: ReturnType<typeof setTimeout> | undefined;
  let syncRetryTimer: ReturnType<typeof setTimeout> | undefined;
  let syncRunning = false;
  let syncQueued = false;
  let syncFailures = 0;
  let link: ChatLink | undefined;
  let self = '';
  let generation = 0;
  let storageKey = '';
  let overviewAt = 0;
  let overviewSeq = 0;
  let appliedOverview = 0;
  const ackTimers = new Map<string, { timer: ReturnType<typeof setTimeout>; generation: number }>();
  const messageHooks = new Set<(message: ChatMessage, person?: Person) => void>();
  const readHooks = new Set<(peerId: string, lastReadId: number, readerId: string) => void>();
  const syncHooks = new Set<() => void>();
  const friendRemovedHooks = new Set<(peerId: string) => void>();

  function touch(peerId: string) {
    mutationSeq += 1;
    peerMutation.set(peerId, mutationSeq);
  }

  /** 订阅服务端推送的完整消息正文；返回取消订阅函数。 */
  function onMessage(hook: (message: ChatMessage, person?: Person) => void) {
    messageHooks.add(hook);
    return () => messageHooks.delete(hook);
  }
  /** 订阅已读位置变化；readerId 用于区分本人多设备同步与对方回执。 */
  function onRead(hook: (peerId: string, lastReadId: number, readerId: string) => void) {
    readHooks.add(hook);
    return () => readHooks.delete(hook);
  }
  /** 订阅“需要重新拉取列表”的信号；正文不会走这条路径。 */
  function onSync(hook: () => void) {
    syncHooks.add(hook);
    return () => syncHooks.delete(hook);
  }
  /** 订阅好友被删除（本人操作或对方操作）的实时信号。 */
  function onFriendRemoved(hook: (peerId: string) => void) {
    friendRemovedHooks.add(hook);
    return () => friendRemovedHooks.delete(hook);
  }

  /** 彻底移除某个会话在本地的痕迹：摘要、待发消息、未读账本与已读游标。 */
  function forgetPeer(peerId: string) {
    const removed = queued.value.filter((entry) => entry.peer === peerId);
    if (removed.length) {
      removed.forEach((entry) => clearAck(entry.clientId));
      queued.value = queued.value.filter((entry) => entry.peer !== peerId);
      persist();
    }
    conversations.value = conversations.value.filter((entry) => entry.id !== peerId);
    ledger.base.delete(peerId);
    ledger.covered.delete(peerId);
    ownCursor.delete(peerId);
    peerCursor.delete(peerId);
    peerMutation.delete(peerId);
    pendingRead.delete(peerId);
  }

  /** 订阅群聊实时正文；返回取消订阅函数。 */
  function onGroupMessage(
    hook: (message: GroupMessage, group?: { id: string; name: string }) => void,
  ) {
    groupMessageHooks.add(hook);
    return () => groupMessageHooks.delete(hook);
  }

  function persist() {
    // 退出/换账号后 self 已清空：迟到的异步回调不得再把旧账号数据写回存储。
    if (!self || !storageKey) return;
    const now = Date.now();
    const kept = queued.value.filter((entry) => now - entry.createdAt < QUEUED_TTL);
    if (kept.length) saveSessionValue(storageKey, JSON.stringify(kept));
    else removeSessionValue(storageKey);
  }

  function restore() {
    if (!storageKey) return;
    queued.value = restoreQueued(sessionValue(storageKey), Date.now());
  }

  /**
   * 概览计数（通知/好友申请）：只用于侧栏角标，不承载消息正文。
   * 用请求序号丢弃过期响应；全局未读由会话列表推导，不受概览覆盖。
   */
  async function refresh(): Promise<boolean> {
    if (!self) return true;
    const ticket = generation;
    const seq = ++overviewSeq;
    try {
      const data = await messagesApi.overview();
      if (ticket !== generation || seq <= appliedOverview) return true;
      appliedOverview = seq;
      unreadNotices.value = data.unreadNotices;
      pendingRequests.value = data.pendingRequests;
      overviewAt = Date.now();
      return true;
    } catch (failure) {
      if (ticket === generation && isAuthLoss(failure)) expire();
      return false;
    }
  }

  /** 会话摘要列表：REST 仍是事实来源；与实时推送按消息 ID 合并，不整表覆盖本地更新。 */
  async function refreshConversations(): Promise<boolean> {
    if (!self) return true;
    const ticket = generation;
    // 版本必须在查询发起时记录：期间收到的消息/已读会把版本推得更大，结果返回时据此判定过时。
    const start = mutationSeq;
    const seq = ++conversationSeq;
    try {
      const data = await messagesApi.conversations();
      if (ticket !== generation) return true;
      // 先发出的查询可能后返回：一旦应用过更大的序号，更旧的响应整体丢弃，避免覆盖新计数。
      if (seq <= appliedConversations) return true;
      appliedConversations = seq;
      mergeFetched(data.items, start);
      return true;
    } catch (failure) {
      if (ticket === generation && isAuthLoss(failure)) expire();
      return false;
    }
  }

  /**
   * REST 结果与实时消息交错：摘要按 lastId 单调合并；查询发起后本地发生过变化的会话
   * 不采用服务端未读基数（保留账本），并安排一次对账；其余会话以服务端快照为准，
   * 同时丢弃已被基数覆盖的本地增量。未读不能简单取 max：合法阅读会让计数变小。
   */
  function mergeFetched(items: Conversation[], start = mutationSeq) {
    const isStale = (peerId: string) => (peerMutation.get(peerId) ?? 0) > start;
    const previousIds = conversations.value.map((item) => item.id);
    const stale = mergeFetchedState(conversations.value, items, isStale);
    for (const item of items) {
      if (isStale(item.id)) continue;
      ledgerSnapshot(ledger, item.id, item.unread, item.lastId);
      syncUnread(item.id);
    }
    for (const id of previousIds) {
      if (!conversations.value.some((item) => item.id === id)) forgetPeer(id);
    }
    if (stale.length) scheduleReconcile();
  }

  /** 用账本重算某个会话的未读数；未读只在这里落地，避免多处直接改 unread 互相覆盖。 */
  function syncUnread(peerId: string) {
    const conversation = conversations.value.find((item) => item.id === peerId);
    if (conversation) conversation.unread = ledgerTotal(ledger, peerId);
  }

  function scheduleReconcile() {
    if (reconcileTimer) return;
    reconcileTimer = setTimeout(() => {
      reconcileTimer = undefined;
      void refreshConversations();
    }, RECONCILE_DELAY);
  }

  function touchGroup(groupId: string) {
    groupMutationSeq += 1;
    groupMutated.set(groupId, groupMutationSeq);
  }

  function sortGroups() {
    groups.value.sort((left, right) => {
      const byTime = Date.parse(right.createdAt) - Date.parse(left.createdAt);
      return Number.isNaN(byTime) || byTime === 0 ? right.lastId - left.lastId : byTime;
    });
  }

  /** 群聊列表以服务端为事实来源；查询期间本地收到新消息的群保留本地未读并在合并时只前进摘要。 */
  function mergeGroupFetched(items: GroupConversation[], start: number) {
    for (const item of items) {
      let current = groups.value.find((group) => group.id === item.id);
      if (!current) {
        current = { ...item, unread: item.unread || 0 };
        groups.value.push(current);
        continue;
      }
      current.name = item.name || current.name;
      current.ownerId = item.ownerId || current.ownerId;
      current.memberCount = item.memberCount || current.memberCount;
      if (item.lastId > current.lastId) {
        current.content = item.content ?? '';
        current.createdAt = item.createdAt;
        current.lastId = item.lastId;
      }
      if ((groupMutated.get(item.id) ?? 0) <= start) current.unread = item.unread || 0;
    }
    sortGroups();
  }

  async function refreshGroups(): Promise<boolean> {
    if (!self) return true;
    const ticket = generation;
    const start = groupMutationSeq;
    const seq = ++groupQuerySeq;
    try {
      const data = await messagesApi.groups();
      if (ticket !== generation) return true;
      if (seq <= appliedGroupQueries) return true;
      appliedGroupQueries = seq;
      mergeGroupFetched(data.items || [], start);
      return true;
    } catch (failure) {
      if (ticket === generation && isAuthLoss(failure)) expire();
      return false;
    }
  }

  async function refreshAll(): Promise<boolean> {
    const [overview, list] = await Promise.all([
      refresh(),
      refreshConversations(),
      // 群聊列表是补充数据：群接口短暂失败不应阻塞私聊同步和页面刷新钩子。
      refreshGroups(),
    ]);
    return overview && list;
  }

  /**
   * 合并恢复/跨实例同步信号：窗口内的多个 sync 只补拉一次，避免 MQ 恢复后出现查询风暴。
   */
  function scheduleSync() {
    if (!self) return;
    if (syncTimer) return;
    syncTimer = setTimeout(() => {
      syncTimer = undefined;
      void runSync();
    }, SYNC_DEBOUNCE);
  }

  /** 执行一次补拉；失败按 1s/2s/3s 退避重试，重试用尽后仍通知页面做分页兜底。 */
  async function runSync() {
    if (!self) return;
    if (syncRunning) {
      syncQueued = true;
      return;
    }
    syncRunning = true;
    const ticket = generation;
    let ok = false;
    try {
      ok = await refreshAll();
    } finally {
      syncRunning = false;
    }
    if (ticket !== generation || !self) return;
    if (ok) {
      syncFailures = 0;
      syncHooks.forEach((hook) => hook());
    } else if (syncFailures < SYNC_MAX_RETRIES) {
      syncFailures += 1;
      syncRetryTimer = setTimeout(() => {
        syncRetryTimer = undefined;
        if (self && ticket === generation) void runSync();
      }, SYNC_RETRY_BASE * syncFailures);
    } else {
      syncFailures = 0;
      syncHooks.forEach((hook) => hook());
    }
    if (syncQueued) {
      syncQueued = false;
      scheduleSync();
    }
  }

  /** 收到一条已提交的消息：去重、更新摘要、计未读，再通知页面。已展示不等于已读。 */
  function receive(message: ChatMessage, person?: Person): boolean {
    if (!self || !message || typeof message.id !== 'number') return false;
    const queuedEntry = findQueued(queued.value, message.clientId, message.senderId, self);
    if (queuedEntry) {
      queued.value.splice(queued.value.indexOf(queuedEntry), 1);
      clearAck(queuedEntry.clientId);
      persist();
    }
    const peer = message.senderId === self ? message.recipientId : message.senderId;
    const result = mergeMessage(conversations.value, seen, message, { self, person: peerPerson(person, peer) });
    if (result.duplicate) return false;
    // 未读只看“消息 ID 是否超过本人已读游标”：已读事件先到、正文后到时不重复计未读。
    if (message.senderId !== self) {
      const own = ownCursor.get(peer) ?? 0;
      if (ledgerReceive(ledger, peer, message.id, own)) touch(peer);
      syncUnread(peer);
    }
    messageHooks.forEach((hook) => hook(message, person));
    return true;
  }

  /** 收到一条已提交群聊消息：去重、更新群摘要与未读数，再通知页面。 */
  function receiveGroup(message: GroupMessage, group?: { id: string; name: string }): boolean {
    if (!self || !message || typeof message.id !== 'number') return false;
    const queuedEntry = findQueued(queued.value, message.clientId, message.senderId, self);
    if (queuedEntry) {
      queued.value.splice(queued.value.indexOf(queuedEntry), 1);
      clearAck(queuedEntry.clientId);
      persist();
    }
    if (groupSeen.has(message.id)) return false;
    groupSeen.add(message.id);
    let conversation = groups.value.find((item) => item.id === message.groupId);
    if (!conversation) {
      conversation = {
        id: message.groupId,
        name: group?.name || '群聊',
        ownerId: '',
        memberCount: 0,
        content: message.content,
        createdAt: message.createdAt,
        lastId: message.id,
        unread: 0,
      };
      groups.value.push(conversation);
    } else if (message.id > conversation.lastId) {
      conversation.content = message.content;
      conversation.createdAt = message.createdAt;
      conversation.lastId = message.id;
    }
    if (group?.name) conversation.name = group.name;
    if (message.senderId !== self) conversation.unread = (conversation.unread || 0) + 1;
    touchGroup(message.groupId);
    sortGroups();
    groupMessageHooks.forEach((hook) => hook(message, group));
    return true;
  }

  /** 推进当前用户在群聊中的已读位置；成功后以服务端返回的剩余未读为准。 */
  async function markGroupRead(groupId: string, lastReadId: number): Promise<void> {
    if (!self || !groupId || !lastReadId) return;
    const ticket = generation;
    try {
      const result = await messagesApi.readGroup(groupId, lastReadId);
      if (ticket !== generation) return;
      const conversation = groups.value.find((item) => item.id === groupId);
      if (conversation) {
        conversation.unread = Number.isFinite(result?.unread) ? result.unread : 0;
        touchGroup(groupId);
      }
    } catch (failure) {
      if (ticket === generation && isAuthLoss(failure)) expire();
    }
  }

  /**
   * 提交本人已读位置：只有“真实展示给本人”的消息才推进，游标单调递增；
   * 同一会话并发调用会合并为一次请求，请求期间更大的目标留给下一轮。
   */
  function markRead(peerId: string, lastReadId: number | null | undefined): Promise<void> {
    if (!self || !lastReadId) return Promise.resolve();
    // 游标已覆盖且没有待提交目标：无需重复请求（滚动会高频触发这里）。
    if (lastReadId <= (ownCursor.get(peerId) ?? 0) && !pendingRead.has(peerId)) return Promise.resolve();
    pendingRead.set(peerId, Math.max(pendingRead.get(peerId) ?? 0, lastReadId));
    const inflight = inFlightRead.get(peerId);
    if (inflight) return inflight;
    const run = async () => {
      try {
        while (pendingRead.has(peerId)) {
          const target = pendingRead.get(peerId) as number;
          pendingRead.delete(peerId);
          const ticket = generation;
          try {
            const result = await messagesApi.readChat(peerId, target);
            if (ticket !== generation) return;
            applyOwnCursor(peerId, result?.lastReadId ?? target);
          } catch (failure) {
            if (ticket !== generation) return;
            if (isAuthLoss(failure)) {
              expire();
              return;
            }
            // 提交失败时保留目标，等页面下一次展示时再试，避免失败风暴。
            pendingRead.set(peerId, Math.max(pendingRead.get(peerId) ?? 0, target));
            return;
          }
        }
      } finally {
        inFlightRead.delete(peerId);
      }
    };
    const promise = run();
    inFlightRead.set(peerId, promise);
    return promise;
  }

  /** 本人阅读游标推进（本地提交成功或本人其它设备已读）：只清除游标覆盖的未读。 */
  function applyOwnCursor(peerId: string, cursor: number) {
    if (!advanceCursor(ownCursor, peerId, cursor)) return;
    const { remainingBase } = ledgerClear(ledger, peerId, cursor);
    syncUnread(peerId);
    touch(peerId);
    // 阅读位置落在服务端基数中间：剩余未读无法用本地消息 ID 换算，交给受版本保护的对账。
    if (remainingBase > 0) scheduleReconcile();
  }

  function clearAck(clientId: string) {
    const entry = ackTimers.get(`${self}:${clientId}`);
    if (entry) clearTimeout(entry.timer);
    ackTimers.delete(`${self}:${clientId}`);
  }

  function retryable(failure: unknown): boolean {
    if (failure instanceof ApiError) return isRetryableCode(failure.code) && failure.status !== 401;
    return true;
  }

  function fail(entry: Queued, error: string, retryable: boolean) {
    entry.state = 'failed';
    entry.error = error;
    entry.retryable = retryable;
    persist();
  }

  /**
   * 一次发送尝试：优先 WebSocket，断线时退回 REST 兼容接口，两条路径共用服务端同一段业务逻辑。
   * 所有异步回调都绑定发送时的 generation：切账号/退出后旧结果直接丢弃。
   */
  function deliver(entry: Queued) {
    // 必须通过响应式数组中的代理对象改状态，直接改原始对象不会触发视图更新。优先通过实时连接发送，并等待服务端确认
    const target = queued.value.find((q) => q.clientId === entry.clientId);
    if (!self || !target) return;
    entry = target;
    const ticket = generation;
    const sender = self;
    entry.state = 'sending';
    entry.error = undefined;
    persist();
    const accepted = entry.kind === 'group'
      ? link?.sendGroup(entry.peer, entry.clientId, entry.content)
      : link?.send(entry.peer, entry.clientId, entry.content);
    if (accepted) {
      clearAck(entry.clientId);
      ackTimers.set(`${sender}:${entry.clientId}`, {
        generation: ticket,
        timer: setTimeout(() => {
          ackTimers.delete(`${sender}:${entry.clientId}`);
          if (ticket !== generation) return;
          if (queued.value.some((q) => q.clientId === entry.clientId && q.state === 'sending')) {
            fail(entry, '等待确认超时，可重试', true);
          }
        }, ACK_TIMEOUT),
      });
      return;
    }
    const grouped = entry.kind === 'group';
    const requestSend = grouped
      ? messagesApi.sendGroup(entry.peer, entry.clientId, entry.content)
      : messagesApi.send(entry.peer, entry.clientId, entry.content);
    void requestSend
      .then((sent) => {
        if (ticket !== generation) return;
        const accepted = grouped ? receiveGroup(sent as GroupMessage) : receive(sent as ChatMessage);
        // REST 兼容路径若没有返回完整消息（例如代理返回空对象），不能把待发消息永久留在“发送中”。
        if (!accepted && queued.value.includes(entry)) {
          fail(entry, '服务端未返回确认，可重试', true);
        }
      })
      .catch((failure: unknown) => {
        if (ticket !== generation) return;
        fail(entry, failure instanceof ApiError ? failure.message : '发送失败，请重试', retryable(failure));
        if (isAuthLoss(failure)) expire();
      });
  }

  /** 发送一条消息：立即入队并尝试投递，页面切换或刷新都不会丢失。将消息放入待发送队列 */
  function send(peer: string, content: string) {
    const text = content.trim();
    if (!text || text.length > 2000) return;
    const entry: Queued = {
      clientId: crypto.randomUUID(),
      peer,
      content: text,
      createdAt: Date.now(),
      state: 'sending',
    };
    queued.value.push(entry);
    deliver(entry);
  }

  /** 发送一条群聊消息：与私聊共用待发队列、超时重试和持久化恢复，按 kind 选择群聊发送路径。 */
  function sendGroup(groupId: string, content: string) {
    const text = content.trim();
    if (!groupId || !text || text.length > 2000) return;
    const entry: Queued = {
      clientId: crypto.randomUUID(),
      peer: groupId,
      kind: 'group',
      content: text,
      createdAt: Date.now(),
      state: 'sending',
    };
    queued.value.push(entry);
    deliver(entry);
  }

  /** 重试失败消息，沿用原 clientId 以保证服务端幂等。 */
  function retry(clientId: string) {
    const entry = queued.value.find((q) => q.clientId === clientId);
    if (entry && entry.state === 'failed') deliver(entry);
  }

  /** 重连/刷新恢复后，对账所有可重试的失败消息（仅一次，避免风暴）。 */
  function retryFailed() {
    queued.value.filter((q) => q.state === 'failed' && q.retryable !== false).forEach((q) => deliver(q));
  }

  function settle(result: AckFrame | NakFrame) {
    if (result.type === 'nak') {
      const entry = queued.value.find((q) => q.clientId === result.clientId);
      if (entry) fail(entry, result.message, result.retryable);
      if (result.code === 'UNAUTHENTICATED' || result.code === 'ROLE_NOT_ASSIGNED') {
        void requestMe();
      }
      return;
    }
    if (result.groupMessage) {
      clearAck(result.clientId);
      receiveGroup(result.groupMessage);
      return;
    }
    if (result.message) {
      clearAck(result.clientId);
      receive(result.message);
      return;
    }
    // ACK 丢失正文：保留待发消息与超时定时器，超时后转为可重试，不静默删除。
  }

  async function requestMe() {
    try {
      await messagesApi.overview();
    } catch (failure) {
      if (isAuthLoss(failure)) expire();
    }
  }

  function handleEvent(event: ChatEvent) {
    switch (event.type) {
      case 'sync':
        scheduleSync();
        break;
      case 'read':
        if (event.readerId === self) {
          // 本人其它设备推进了阅读位置：按游标清掉已覆盖的未读，保留之后的新消息。
          applyOwnCursor(event.peerId, event.lastReadId);
        } else {
          peerCursor.set(event.peerId, Math.max(peerCursor.get(event.peerId) ?? 0, event.lastReadId));
        }
        readHooks.forEach((hook) => hook(event.peerId, event.lastReadId, event.readerId));
        break;
      case 'friend':
        if (event.action === 'removed') {
          forgetPeer(event.peerId);
          friendRemovedHooks.forEach((hook) => hook(event.peerId));
        }
        revision.value++;
        void refresh();
        syncHooks.forEach((hook) => hook());
        break;
      case 'notice':
        revision.value++;
        void refresh();
        syncHooks.forEach((hook) => hook());
        break;
      case 'presence':
        online.value[event.userId] = event.online;
        break;
      case 'presence-snapshot':
        online.value = Object.fromEntries(event.items.map((item) => [item.userId, item.online]));
        break;
      case 'connection':
        connections.value = event.connections;
        break;
    }
  }

  /** 关闭连接与内存状态；账号数据由 stop() 统一清理。 */
  function teardown() {
    generation++;
    void link?.close();
    link = undefined;
    status.value = 'idle';
    roleRevoked.value = false;
    evicted.value = false;
    connections.value = 0;
    online.value = {};
    activePeer.value = null;
    activeGroup.value = null;
    ackTimers.forEach(({ timer }) => clearTimeout(timer));
    ackTimers.clear();
    pendingRead.clear();
    inFlightRead.clear();
    if (reconcileTimer) clearTimeout(reconcileTimer);
    reconcileTimer = undefined;
    if (syncTimer) clearTimeout(syncTimer);
    syncTimer = undefined;
    if (syncRetryTimer) clearTimeout(syncRetryTimer);
    syncRetryTimer = undefined;
    syncRunning = false;
    syncQueued = false;
    syncFailures = 0;
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', visible);
  }

  function resetAccount() {
    self = '';
    storageKey = '';
    queued.value = [];
    conversations.value = [];
    groups.value = [];
    groupSeen.clear();
    groupMutated.clear();
    groupMutationSeq = 0;
    groupQuerySeq = 0;
    appliedGroupQueries = 0;
    activeGroup.value = null;
    seen.clear();
    ownCursor.clear();
    ledger.base.clear();
    ledger.covered.clear();
    peerCursor.clear();
    peerMutation.clear();
    mutationSeq = 0;
    conversationSeq = 0;
    appliedConversations = 0;
    unreadNotices.value = pendingRequests.value = 0;
    linkBlocked.value = '';
    overviewSeq = 0;
    appliedOverview = 0;
  }

  /** 认证彻底失效：先删持久化待发队列，再清内存，旧消息不会在下次登录自动发送。 */
  function expire() {
    if (self) removeSessionValue(queueKey(self));
    stop();
    globalThis.dispatchEvent?.(new Event('auth-expired'));
  }

  /** 主动退出：清除该账号的持久化待发队列与内存状态。 */
  function logout() {
    const id = self || useAppStore().user?.id;
    if (id) removeSessionValue(queueKey(id));
    stop();
  }

  function queueKey(id: string) {
    return `kaoyan-chat-queue:${id}`;
  }

  /** 连接、订阅与账号状态清理：退出、换账号、切换角色都走这里。 */
  function stop() {
    teardown();
    resetAccount();
  }

  function visible() {
    if (typeof document !== 'undefined' && document.hidden) return;
    if (!self) return;
    // 页面重新可见时做一次恢复同步；不做固定间隔轮询。
    if (Date.now() - overviewAt > 30000) void refreshAll();
  }

  /** 登录恢复后建立实时通道；重复调用等价于换一条新连接。 */
  function start() {
    const app = useAppStore();
    const user = app.user;
    if (!user || !['STUDENT', 'TEACHER'].includes(user.activeRole || '')) {
      stop();
      return;
    }
    stop();
    const ticket = ++generation;
    self = user.id;
    storageKey = queueKey(user.id);
    restore();
    status.value = 'connecting';
    if (typeof document !== 'undefined') document.addEventListener('visibilitychange', visible);
    link = connectChat({
      onState: (state) => {
        if (ticket === generation) status.value = state;
      },
      onConnected: () => {
        if (ticket !== generation) return;
        void refreshAll();
        retryFailed();
      },
      onMessage: (message, person) => {
        if (ticket === generation) receive(message, person);
      },
      onGroupMessage: (message, group) => {
        if (ticket === generation) receiveGroup(message, group);
      },
      onAck: (ack) => {
        if (ticket === generation) settle(ack);
      },
      onNak: (nak) => {
        if (ticket === generation) settle(nak);
      },
      onEvent: (event) => {
        if (ticket === generation) handleEvent(event);
      },
      onExpired: () => {
        if (ticket === generation) expire();
      },
      onRoleRevoked: () => {
        if (ticket !== generation) return;
        roleRevoked.value = true;
        status.value = 'idle';
      },
      onEvicted: () => {
        if (ticket !== generation) return;
        evicted.value = true;
        status.value = 'idle';
      },
      onDropped: () => {
        if (ticket === generation) droppedFrames.value += 1;
      },
      onBlocked: (reason) => {
        if (ticket === generation) linkBlocked.value = reason ?? '';
      },
    });
  }

  return {
    unreadChats,
    unreadNotices,
    pendingRequests,
    revision,
    status,
    connected,
    roleRevoked,
    evicted,
    linkBlocked,
    droppedFrames,
    connections,
    online,
    conversations,
    groups,
    queued,
    activePeer,
    activeGroup,
    start,
    stop,
    logout,
    refresh,
    refreshAll,
    refreshConversations,
    refreshGroups,
    send,
    sendGroup,
    markGroupRead,
    retry,
    markRead,
    onMessage,
    onGroupMessage,
    onRead,
    onSync,
    onFriendRemoved,
    forgetPeer,
    /** 仅供单元测试同步驱动内部状态；生产代码不应调用。 */
    __test: { receive, receiveGroup, settle, handleEvent, deliver, retryFailed, mergeFetched, mergeGroupFetched, markRead, markGroupRead, applyOwnCursor, retry, logout, expire },
  };
});
