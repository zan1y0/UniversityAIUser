import type { ChatMessage, Conversation, Person } from '../api/messages';

/** 待发消息：刷新后 sending 一律降级为可重试 failed，clientId 始终保持不变。 */
export interface Queued {
  clientId: string;
  peer: string;
  content: string;
  createdAt: number;
  state: 'sending' | 'failed';
  error?: string;
  retryable?: boolean;
}

/** 待发队列保留时长；过期条目会被丢弃，避免旧草稿无限堆积。 */
export const QUEUED_TTL = 24 * 60 * 60 * 1000;

const NON_RETRYABLE = new Set(['VALIDATION_FAILED', 'IDEMPOTENCY_CONFLICT', 'NOT_FRIENDS', 'FORBIDDEN', 'ROLE_NOT_ASSIGNED']);

/** 业务拒绝（重试也不会成功）与可重试错误（网络、内部错误、需先续期）的区分。 */
export function isRetryableCode(code: string): boolean {
  return !NON_RETRYABLE.has(code);
}

function sortConversations(list: Conversation[]): void {
  list.sort((left, right) => {
    const byTime = Date.parse(right.createdAt) - Date.parse(left.createdAt);
    return Number.isNaN(byTime) || byTime === 0 ? right.lastId - left.lastId : byTime;
  });
}

/**
 * 协议约定：message 帧的 person 是“该帧接收方视角的对方资料”。
 * 接收方收到的 person.id 等于发送者，发送方（含第二设备）收到的 person.id 等于接收者。
 * 只接受与当前会话对方一致的资料，防止把本人姓名写进会话。
 */
export function peerPerson(person: Person | undefined, peerId: string): Person | undefined {
  if (!person || !person.id || person.id !== peerId) return undefined;
  return person;
}

/** 正文按数据库 ID 升序排列：ID 是服务端提交顺序，也是分页游标。 */
function sortChat(list: ChatMessage[]): void {
  list.sort((left, right) => left.id - right.id);
}

/**
 * 判断两条正文是否是同一条已提交消息。
 * <p>优先数据库 ID；`clientId` 只在同一发送者内才有幂等意义——数据库唯一约束是
 * `(sender_id, client_id)`，不同发送者对同一个 `clientId` 是两条合法消息。</p>
 */
export function sameChatMessage(left: ChatMessage, right: ChatMessage): boolean {
  if (left.id === right.id) return true;
  return left.senderId === right.senderId && left.clientId === right.clientId;
}

/**
 * 把一条实时正文并入按数据库 ID 升序的列表（页面正文区与历史合并共用）。
 *
 * @param list 页面已展示的正文列表，原地更新
 * @param message 实时推送或历史返回的一条正文
 * @returns 是否真正新增；重复推送、同一发送者的重试回显返回 false
 */
export function insertChatMessage(list: ChatMessage[], message: ChatMessage): boolean {
  if (list.some((item) => sameChatMessage(item, message))) return false;
  list.push(message);
  sortChat(list);
  return true;
}

/**
 * 合并历史分页与已展示正文：按数据库 ID 去重、同一发送者的 clientId 回显去重，并按 ID 升序。
 * <p>原地合并可以保留查询期间实时新增的正文，避免旧响应把新消息覆盖掉。</p>
 *
 * @param list 已展示的正文列表，原地更新
 * @param incoming 历史查询返回的正文
 * @returns 新增条数，重复历史返回 0
 */
export function mergeChatHistory(list: ChatMessage[], incoming: ChatMessage[]): number {
  let added = 0;
  for (const message of incoming) if (insertChatMessage(list, message)) added += 1;
  return added;
}

export interface MergeOptions {
  self: string;
  person?: Person;
}

export interface MergeResult {
  created: boolean;
  duplicate: boolean;
}

/**
 * 把一条实时/查询到的消息合并进会话列表。
 *
 * <ul>
 *   <li>按数据库消息 ID 去重：重复消息不触发任何状态变化（seen 由调用方长期持有）。</li>
 *   <li>摘要只接受比当前 lastId 更新的消息；乱序旧消息不覆盖最新内容与时间。</li>
 *   <li>首次收到该对方的消息时创建会话；只有 person.id 等于会话对方时才用来补展示名。</li>
 *   <li>未读不在这里计算：服务端未读基数与本机增量由未读账本（UnreadLedger）分开记录。</li>
 * </ul>
 */
export function mergeMessage(list: Conversation[], seen: Set<number>, message: ChatMessage, options: MergeOptions): MergeResult {
  if (seen.has(message.id)) return { created: false, duplicate: true };
  seen.add(message.id);
  const mine = message.senderId === options.self;
  const peer = mine ? message.recipientId : message.senderId;
  let conversation = list.find((item) => item.id === peer);
  let created = false;
  if (!conversation) {
    conversation = {
      id: peer,
      displayName: peerPerson(options.person, peer)?.displayName ?? '',
      content: message.content,
      createdAt: message.createdAt,
      lastId: message.id,
      unread: 0,
    };
    list.push(conversation);
    created = true;
  } else if (message.id > conversation.lastId) {
    conversation.content = message.content;
    conversation.createdAt = message.createdAt;
    conversation.lastId = message.id;
  }
  if (!conversation.displayName) conversation.displayName = peerPerson(options.person, peer)?.displayName ?? '';
  sortConversations(list);
  return { created, duplicate: false };
}

/**
 * 推进本人阅读游标；游标单调递增，旧事件或重复事件不得回退。
 *
 * @returns 是否真的推进
 */
export function advanceCursor(cursors: Map<string, number>, peerId: string, lastReadId: number | null | undefined): boolean {
  if (!lastReadId || !Number.isFinite(lastReadId)) return false;
  const current = cursors.get(peerId) ?? 0;
  if (lastReadId <= current) return false;
  cursors.set(peerId, lastReadId);
  return true;
}

/**
 * 只清除被阅读游标覆盖的未读消息 ID，保留 id > lastReadId 的消息。
 *
 * @returns 实际清除的条数
 */
export function clearUnread(unread: Map<string, Set<number>>, peerId: string, lastReadId: number | null | undefined): number {
  const ids = unread.get(peerId);
  if (!ids || !lastReadId) return 0;
  let removed = 0;
  for (const id of ids) {
    if (id <= lastReadId) {
      ids.delete(id);
      removed += 1;
    }
  }
  if (ids.size === 0) unread.delete(peerId);
  return removed;
}

/**
 * 合并一次 REST 会话查询的结果（摘要与展示名）。
 *
 * <p>查询发起后本地发生过相关变化的会话（{@code isStale} 为真）不采用服务端未读数，
 * 由调用方结合未读账本保留本地增量，并把对方 ID 返回给调用方触发一次对账；摘要仍按 lastId 单调合并。</p>
 *
 * @returns 需要重新对账的对方 ID
 */
export function mergeFetched(
  list: Conversation[],
  items: readonly Pick<Conversation, 'id' | 'displayName' | 'content' | 'createdAt' | 'lastId' | 'unread'>[],
  isStale: (peerId: string) => boolean,
): string[] {
  const stale: string[] = [];
  for (const item of items) {
    let conversation = list.find((entry) => entry.id === item.id);
    if (!conversation) {
      conversation = {
        id: item.id,
        displayName: item.displayName ?? '',
        content: item.content,
        createdAt: item.createdAt,
        lastId: item.lastId,
        unread: 0,
      };
      list.push(conversation);
      continue;
    }
    if (item.displayName) conversation.displayName = item.displayName;
    if (item.lastId > conversation.lastId) {
      conversation.content = item.content;
      conversation.createdAt = item.createdAt;
      conversation.lastId = item.lastId;
    }
    if (isStale(item.id)) stale.push(item.id);
  }
  // 服务端已不存在的会话（例如被删除）保留本地记录，避免丢失未读数；摘要由后续事件修正。
  sortConversations(list);
  return stale;
}

/**
 * 从 sessionStorage 恢复待发队列：发送中状态转为可重试失败，保留原 clientId；
 * 过期或损坏数据直接丢弃。
 */
export function restoreQueued(raw: string | null, now: number): Queued[] {
  if (!raw) return [];
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return [];
  }
  if (!Array.isArray(parsed)) return [];
  const restored: Queued[] = [];
  for (const item of parsed) {
    if (typeof item !== 'object' || item === null) continue;
    const record = item as Record<string, unknown>;
    if (typeof record.clientId !== 'string' || record.clientId.length === 0) continue;
    if (typeof record.peer !== 'string' || typeof record.content !== 'string') continue;
    if (typeof record.createdAt !== 'number' || !Number.isFinite(record.createdAt)) continue;
    const age = now - record.createdAt;
    // 允许 ±5 分钟时钟偏差；超过保留期视为过期草稿。
    if (age < -5 * 60 * 1000 || age > QUEUED_TTL) continue;
    restored.push({
      clientId: record.clientId,
      peer: record.peer,
      content: record.content,
      createdAt: record.createdAt,
      state: 'failed',
      error: record.state === 'sending' ? '刷新后未确认，可重试' : typeof record.error === 'string' ? record.error : '发送失败，可重试',
      retryable: record.retryable !== false,
    });
  }
  return restored;
}

/**
 * 待发消息与确认消息的匹配：clientId 必须属于本人，避免不同账号相同 clientId 误合并。
 *
 * <p>发送方自己收到的正文帧只用于多设备同步：只要该消息在历史上出现过，就说明服务端已确认，
 * 因此同 clientId 的待发条目可以安全移除。</p>
 */
export function findQueued(list: Queued[], clientId: string, senderId: string, self: string): Queued | undefined {
  if (senderId !== self) return undefined;
  return list.find((item) => item.clientId === clientId);
}

/**
 * 未读账本：把“服务端未读基数”和“本机实时增量”分开记录。
 *
 * <p>REST 会话列表只给未读条数、不给消息 ID，因此本地无法把基数换算成具体消息；
 * 账本用 {@code base.lastId} 标记基数覆盖到的最大消息 ID：本机只在 {@code id > base.lastId}
 * 时把实时消息记为增量，已读游标推进到基数末尾时直接清零基数，部分推进则交给服务端对账。</p>
 */
export interface UnreadLedger {
  /** 对方 ID → 服务端未读基数与基数覆盖到的最大消息 ID。 */
  base: Map<string, { count: number; lastId: number }>;
  /** 对方 ID → 未被服务端基数覆盖、且尚未被本人阅读游标清除的实时消息 ID。 */
  covered: Map<string, Set<number>>;
}

/** 新建空账本。 */
export function emptyLedger(): UnreadLedger {
  return { base: new Map(), covered: new Map() };
}

/** 当前未读总数 = 服务端基数 + 基数之外的本地实时增量。 */
export function ledgerTotal(ledger: UnreadLedger, peerId: string): number {
  const base = ledger.base.get(peerId);
  const floor = base?.lastId ?? 0;
  let total = base?.count ?? 0;
  const covered = ledger.covered.get(peerId);
  if (covered) for (const id of covered) if (id > floor) total += 1;
  return total;
}

/** 采用一次服务端快照：替换基数，并丢掉已被基数覆盖的本地增量。 */
export function ledgerSnapshot(ledger: UnreadLedger, peerId: string, count: number, lastId: number): void {
  const floor = Number.isFinite(lastId) ? Math.max(0, lastId) : 0;
  ledger.base.set(peerId, { count: Number.isFinite(count) ? Math.max(0, count) : 0, lastId: floor });
  const covered = ledger.covered.get(peerId);
  if (!covered) return;
  for (const id of covered) if (id <= floor) covered.delete(id);
  if (covered.size === 0) ledger.covered.delete(peerId);
}

/**
 * 记录一条实时消息的未读增量：本人已读游标覆盖或服务端基数已包含的消息不重复计数。
 *
 * @returns 是否产生新的未读
 */
export function ledgerReceive(ledger: UnreadLedger, peerId: string, messageId: number, ownReadId: number): boolean {
  if (!Number.isFinite(messageId) || messageId <= ownReadId) return false;
  const base = ledger.base.get(peerId);
  if (base && messageId <= base.lastId) return false;
  let covered = ledger.covered.get(peerId);
  if (!covered) ledger.covered.set(peerId, (covered = new Set()));
  if (covered.has(messageId)) return false;
  covered.add(messageId);
  return true;
}

/**
 * 本人阅读游标推进：清掉游标覆盖的本地增量；游标到达基数末尾时基数归零。
 * 游标只落在基数中间时剩余基数无法精确换算，调用方应做一次受版本保护的对账。
 *
 * @returns 对账后仍无法确认的剩余基数（0 表示已确定清零）
 */
export function ledgerClear(ledger: UnreadLedger, peerId: string, cursor: number): { remainingBase: number } {
  const covered = ledger.covered.get(peerId);
  if (covered) {
    for (const id of covered) if (id <= cursor) covered.delete(id);
    if (covered.size === 0) ledger.covered.delete(peerId);
  }
  const base = ledger.base.get(peerId);
  if (base && cursor >= base.lastId) base.count = 0;
  return { remainingBase: base?.count ?? 0 };
}

/**
 * 当前会话尚未被历史确认的待发消息：按“发送者 + clientId”匹配，不能用 clientId 单独去重。
 */
export function unconfirmedQueued(
  queue: readonly Queued[],
  history: readonly Pick<ChatMessage, 'senderId' | 'clientId'>[],
  peerId: string | null | undefined,
  self: string,
): Queued[] {
  if (!peerId) return [];
  return queue.filter(
    (entry) => entry.peer === peerId && !history.some((item) => item.senderId === self && item.clientId === entry.clientId),
  );
}

/** 会话游标（例如对方已读位置）只能前进，历史查询结果不得回退实时事件推进过的值。 */
export function laterCursor(current: number, incoming: number | null | undefined): number {
  if (!incoming || !Number.isFinite(incoming)) return current;
  return incoming > current ? incoming : current;
}
