import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type {
  MsgConversation,
  MsgFriendRequest,
  MsgNotice,
  MsgOverview,
  MsgPerson,
} from '../api/generated';

const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');

export const useMessagesStore = defineStore('messages-live', () => {
  const overview = ref<MsgOverview | null>(null);
  const conversations = ref<MsgConversation[]>([]);
  const friends = ref<MsgPerson[]>([]);
  const requests = ref<MsgFriendRequest[]>([]);
  const notices = ref<MsgNotice[]>([]);
  const noticeHasMore = ref(false);
  const loading = ref(false);
  const error = ref('');
  const connected = ref(false);
  let source: EventSource | undefined;
  let timer = 0;

  const unreadChats = computed(() => overview.value?.unreadChats ?? 0);
  const unreadNotices = computed(() => overview.value?.unreadNotices ?? 0);
  const pendingRequests = computed(() => overview.value?.pendingRequests ?? 0);
  const unreadTotal = computed(
    () => unreadChats.value + unreadNotices.value + pendingRequests.value,
  );

  function fail(cause: unknown, fallback: string) {
    error.value = cause instanceof ApiError ? cause.message : fallback;
    return error.value;
  }

  async function loadOverview() {
    try {
      overview.value = await execute('msg001', {});
    } catch (failure) {
      fail(failure, '未读状态读取失败');
    }
  }

  async function loadConversations() {
    try {
      conversations.value = (await execute('msg008', {})).items;
    } catch (failure) {
      fail(failure, '会话列表读取失败');
    }
  }

  async function loadFriends() {
    try {
      friends.value = (await execute('msg003', {})).items;
    } catch (failure) {
      fail(failure, '通讯录读取失败');
    }
  }

  async function loadRequests() {
    try {
      requests.value = (await execute('msg005', {})).items;
    } catch (failure) {
      fail(failure, '好友申请读取失败');
    }
  }

  async function loadNotices(reset = true) {
    try {
      const before = reset ? undefined : notices.value[notices.value.length - 1]?.id;
      const page = await execute('msg012', {
        query: { limit: 30, ...(before ? { before } : {}) },
      });
      notices.value = reset ? page.items : [...notices.value, ...page.items];
      noticeHasMore.value = page.hasMore;
    } catch (failure) {
      fail(failure, '教学通知读取失败');
    }
  }

  async function refreshAll() {
    loading.value = true;
    error.value = '';
    await Promise.all([loadOverview(), loadConversations(), loadRequests()]);
    loading.value = false;
  }

  /** 消息 SSE 只有「有变化」这一层语义，收到任何事件都重新拉一次摘要即可。 */
  function connect() {
    if (source) return;
    source = new EventSource(`${base}/messages/events`, { withCredentials: true });
    source.onopen = () => (connected.value = true);
    source.onerror = () => (connected.value = false);
    source.onmessage = () => void loadOverview();
    for (const name of ['messages.changed', 'message.changed', 'chat.changed', 'notice.changed'])
      source.addEventListener(name, () => void loadOverview());
    timer = window.setInterval(() => {
      if (!document.hidden) void loadOverview();
    }, 20000);
  }

  function disconnect() {
    source?.close();
    source = undefined;
    connected.value = false;
    if (timer) window.clearInterval(timer);
    timer = 0;
  }

  return {
    overview,
    conversations,
    friends,
    requests,
    notices,
    noticeHasMore,
    loading,
    error,
    connected,
    unreadChats,
    unreadNotices,
    pendingRequests,
    unreadTotal,
    loadOverview,
    loadConversations,
    loadFriends,
    loadRequests,
    loadNotices,
    refreshAll,
    connect,
    disconnect,
  };
});
