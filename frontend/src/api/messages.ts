import { request } from './client';
import { execute } from './contract';

export interface Person {
  id: string;
  displayName: string;
  friend?: boolean;
}
export interface FriendRequest {
  id: string;
  senderId: string;
  recipientId: string;
  displayName: string;
  greeting: string;
  status: 'pending' | 'accepted' | 'rejected';
  updatedAt: string;
}
export interface ChatMessage {
  id: number;
  senderId: string;
  recipientId: string;
  clientId: string;
  content: string;
  createdAt: string;
}
export interface Conversation extends Person {
  content: string;
  createdAt: string;
  lastId: number;
  unread: number;
}
export interface GroupMessage {
  id: number;
  groupId: string;
  senderId: string;
  senderName: string;
  clientId: string;
  content: string;
  createdAt: string;
}
export interface GroupSummary {
  id: string;
  name: string;
  ownerId: string;
  memberCount: number;
  members: Person[];
}
export interface GroupConversation {
  id: string;
  name: string;
  ownerId: string;
  memberCount: number;
  content: string;
  createdAt: string;
  lastId: number;
  unread: number;
}
export interface GroupHistory {
  items: GroupMessage[];
  hasMore: boolean;
  group: GroupSummary;
}
export interface TeachingNotice {
  id: number;
  actorId: string;
  actorName: string;
  taskId: string;
  kind: string;
  title: string;
  content: string;
  createdAt: string;
  read: boolean;
}
export interface Overview {
  unreadChats: number;
  unreadNotices: number;
  pendingRequests: number;
  revision: string;
}
export interface History {
  items: ChatMessage[];
  hasMore: boolean;
  friend: boolean;
  peerReadId: number;
}
export interface NoticePage {
  items: TeachingNotice[];
  hasMore: boolean;
}
export const messagesApi = {
  overview: () => execute('msg001', {}),
  search: (q: string) => execute('msg002', { query: { q } }),
  friends: () => execute('msg003', {}),
  requests: () => execute('msg005', {}),
  apply: (userId: string, greeting: string) => execute('msg006', { body: { userId, greeting } }),
  respond: (id: string, accept: boolean) => execute('msg007', { path: { id }, body: { accept } }),
  removeFriend: (id: string) => execute('msg004', { path: { id } }),
  conversations: () => execute('msg008', {}),
  history: (id: string, before?: number) =>
    execute('msg009', { path: { id }, query: before ? { before } : {} }),
  send: (id: string, clientId: string, content: string) =>
    execute('msg010', { path: { id }, body: { clientId, content } }),
  readChat: (id: string, lastReadId: number) =>
    execute('msg011', { path: { id }, body: { lastReadId } }),
  notices: (before?: number) => execute('msg012', { query: before ? { before } : {} }),
  readNotice: (id: number) => execute('msg013', { path: { id: String(id) } }),
  readAllNotices: () => execute('msg014', {}),
  groups: async () => (await request('/messages/groups')) as { items: GroupConversation[] },
  createGroup: async (name: string, memberIds: string[]) =>
    (await request('/messages/groups', { method: 'POST', body: { name, memberIds } })) as GroupSummary,
  groupDetail: async (id: string) =>
    (await request(`/messages/groups/${encodeURIComponent(id)}`)) as GroupSummary,
  groupHistory: async (id: string, before?: number) =>
    (await request(
      `/messages/groups/${encodeURIComponent(id)}/messages${before ? `?before=${before}` : ''}`,
    )) as GroupHistory,
  sendGroup: async (id: string, clientId: string, content: string) =>
    (await request(`/messages/groups/${encodeURIComponent(id)}/messages`, {
      method: 'POST',
      body: { clientId, content },
    })) as GroupMessage,
  readGroup: async (id: string, lastReadId: number) =>
    (await request(`/messages/groups/${encodeURIComponent(id)}/read`, {
      method: 'POST',
      body: { lastReadId },
    })) as { lastReadId: number; unread: number },
};
