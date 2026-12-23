import type { ChatMessage, GroupMessage } from '../api/messages';

/** 推送中携带的对方展示信息：该帧接收方视角的对方资料（接收方看到发送者，发送方看到接收者）。 */
export interface Person {
  id: string;
  displayName: string;
}

/** 业务成功确认：只代表服务端已提交数据库，不代表接收方已收到。 */
export interface AckFrame {
  type: 'ack';
  clientId: string;
  messageId?: number;
  message?: ChatMessage;
  /** 群聊消息确认：message 字段在协议上仍复用同一个键，解析后按是否有 groupId 分流。 */
  groupMessage?: GroupMessage;
}

/** 业务拒绝：客户端必须保留待发消息。retryable 区分网络/内部错误与业务拒绝。 */
export interface NakFrame {
  type: 'nak';
  clientId: string;
  code: string;
  message: string;
  retryable: boolean;
}

export interface ReadEvent {
  type: 'read';
  peerId: string;
  lastReadId: number;
  readerId: string;
}

export interface SyncEvent {
  type: 'sync';
  /** mq-recovered 表示 MQ 中断后恢复，断线期间可能有广播丢失，需要完整补拉。 */
  reason?: string;
}

export interface FriendEvent {
  type: 'friend';
  peerId: string;
  action: string;
}

export interface NoticeEvent {
  type: 'notice';
  id: number;
  kind: string;
}

export interface PresenceEvent {
  type: 'presence';
  userId: string;
  online: boolean;
}

export interface PresenceSnapshotEvent {
  type: 'presence-snapshot';
  items: Array<{ userId: string; online: boolean }>;
}

export interface ConnectionEvent {
  type: 'connection';
  connections: number;
}

export type ChatEvent =
  | ReadEvent
  | SyncEvent
  | FriendEvent
  | NoticeEvent
  | PresenceEvent
  | PresenceSnapshotEvent
  | ConnectionEvent;

export type Inbound =
  | { kind: 'message'; message: ChatMessage; person?: Person }
  | { kind: 'group-message'; message: GroupMessage; group?: { id: string; name: string } }
  | { kind: 'ack'; ack: AckFrame }
  | { kind: 'nak'; nak: NakFrame }
  | { kind: 'event'; event: ChatEvent };

function object(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown): value is string {
  return typeof value === 'string';
}

function integer(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value);
}

/** 数据库消息体运行时校验；字段类型不对时整帧丢弃，绝不把半成品塞进列表。 */
export function chatMessage(value: unknown): ChatMessage | null {
  if (!object(value)) return null;
  const { id, senderId, recipientId, clientId, content, createdAt } = value;
  if (!integer(id) || id <= 0) return null;
  if (!text(senderId) || !text(recipientId) || !text(clientId) || !text(content) || !text(createdAt)) return null;
  return { id, senderId, recipientId, clientId, content, createdAt };
}

/** 群聊消息体运行时校验；字段类型不对时整帧丢弃。 */
export function groupMessage(value: unknown): GroupMessage | null {
  if (!object(value)) return null;
  const { id, groupId, senderId, senderName, clientId, content, createdAt } = value;
  if (!integer(id) || id <= 0) return null;
  if (
    !text(groupId) ||
    !text(senderId) ||
    !text(senderName) ||
    !text(clientId) ||
    !text(content) ||
    !text(createdAt)
  )
    return null;
  return { id, groupId, senderId, senderName, clientId, content, createdAt };
}

function groupInfo(value: unknown): { id: string; name: string } | null {
  if (!object(value) || !text(value.id) || !text(value.name)) return null;
  return { id: value.id, name: value.name };
}

function person(value: unknown): Person | null {
  if (!object(value)) return null;
  if (!text(value.id) || !text(value.displayName)) return null;
  return { id: value.id, displayName: value.displayName };
}

function event(value: Record<string, unknown>): ChatEvent | null {
  switch (value.type) {
    case 'sync':
      return value.reason === undefined || text(value.reason) ? { type: 'sync', reason: value.reason as string | undefined } : null;
    case 'read':
      if (!text(value.peerId) || !text(value.readerId) || !integer(value.lastReadId) || value.lastReadId < 0) return null;
      return { type: 'read', peerId: value.peerId, readerId: value.readerId, lastReadId: value.lastReadId };
    case 'friend':
      if (!text(value.peerId) || !text(value.action)) return null;
      return { type: 'friend', peerId: value.peerId, action: value.action };
    case 'notice':
      if (!integer(value.id) || !text(value.kind)) return null;
      return { type: 'notice', id: value.id, kind: value.kind };
    case 'presence':
      if (!text(value.userId) || typeof value.online !== 'boolean') return null;
      return { type: 'presence', userId: value.userId, online: value.online };
    case 'presence-snapshot': {
      if (!Array.isArray(value.items)) return null;
      const items: Array<{ userId: string; online: boolean }> = [];
      for (const item of value.items) {
        if (!object(item) || !text(item.userId) || typeof item.online !== 'boolean') return null;
        items.push({ userId: item.userId, online: item.online });
      }
      return { type: 'presence-snapshot', items };
    }
    case 'connection':
      if (!integer(value.connections) || value.connections < 0) return null;
      return { type: 'connection', connections: value.connections };
    default:
      return null;
  }
}

/**
 * 解析一帧入站 STOMP JSON。
 *
 * <p>协议与后端 {@code ChatRealtimeGateway} 一一对应：正文 {@code {type:"message",message,person}}、
 * 成功确认 {@code {type:"ack",clientId,messageId,message}}、业务拒绝 {@code {type:"nak",...}}、
 * 状态事件 {@code {type:"read"|"sync"|...}}。任何字段校验失败都返回 null，由调用方计数丢弃。</p>
 */
export function parseInbound(raw: unknown): Inbound | null {
  if (!object(raw) || !text(raw.type)) return null;
  if (raw.type === 'message') {
    const message = chatMessage(raw.message);
    if (!message) return null;
    // person 是“该帧接收方视角的对方资料”：接收方得到发送者，发送方（含多设备）得到接收者。
    const peer = raw.person === undefined ? undefined : person(raw.person);
    if (raw.person !== undefined && !peer) return null;
    if (peer && peer.id !== message.senderId && peer.id !== message.recipientId) return null;
    return { kind: 'message', message, person: peer ?? undefined };
  }
  if (raw.type === 'group-message') {
    const message = groupMessage(raw.message);
    if (!message) return null;
    const group = raw.group === undefined ? undefined : groupInfo(raw.group);
    if (raw.group !== undefined && !group) return null;
    if (group && group.id !== message.groupId) return null;
    return { kind: 'group-message', message, group: group ?? undefined };
  }
  if (raw.type === 'ack') {
    // 旧实现用 {type:"ack", error:{...}} 表达失败，会被误判为成功；失败必须走 nak。
    if ('error' in raw) return null;
    let message: ChatMessage | undefined;
    let group: GroupMessage | undefined;
    if (raw.message !== undefined) {
      if (object(raw.message) && 'groupId' in raw.message) {
        group = groupMessage(raw.message) ?? undefined;
        if (!group) return null;
      } else {
        message = chatMessage(raw.message) ?? undefined;
        if (!message) return null;
      }
    }
    if (!text(raw.clientId) || raw.clientId.length === 0) return null;
    return {
      kind: 'ack',
      ack: {
        type: 'ack',
        clientId: raw.clientId,
        messageId: integer(raw.messageId) ? raw.messageId : undefined,
        message,
        groupMessage: group,
      },
    };
  }
  if (raw.type === 'nak') {
    if (!text(raw.clientId) || !text(raw.code) || !text(raw.message)) return null;
    return {
      kind: 'nak',
      nak: { type: 'nak', clientId: raw.clientId, code: raw.code, message: raw.message, retryable: raw.retryable !== false },
    };
  }
  const parsed = event(raw);
  return parsed ? { kind: 'event', event: parsed } : null;
}

/** 解析 STOMP 文本正文；非法 JSON 返回 null。 */
export function parseFrame(body: string): Inbound | null {
  try {
    return parseInbound(JSON.parse(body));
  } catch {
    return null;
  }
}
