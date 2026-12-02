import { defineStore } from 'pinia';
import { ref } from 'vue';
import { messagesApi, subscribeMessages } from '../api/messages';

export const useMessagesStore = defineStore('messages', () => {
  const unreadChats = ref(0),
    unreadNotices = ref(0),
    pendingRequests = ref(0);
  const revision = ref(''),
    connected = ref(false);
  let close: (() => void) | undefined;
  let timer: ReturnType<typeof setInterval> | undefined;
  let generation = 0;
  let loading = false;
  let again = false;
  let active = false;
  async function refresh() {
    if (loading) {
      again = true;
      return;
    }
    const current = generation;
    loading = true;
    try {
      const data = await messagesApi.overview();
      if (current !== generation) return;
      unreadChats.value = data.unreadChats;
      unreadNotices.value = data.unreadNotices;
      pendingRequests.value = data.pendingRequests;
      revision.value = data.revision;
    } catch {
      if (current === generation) connected.value = false;
    } finally {
      loading = false;
      if (again) {
        again = false;
        if (active) void refresh();
      }
    }
  }
  function stop() {
    active = false;
    generation++;
    close?.();
    close = undefined;
    clearInterval(timer);
    timer = undefined;
    connected.value = false;
    revision.value = '';
    unreadChats.value = unreadNotices.value = pendingRequests.value = 0;
    document.removeEventListener('visibilitychange', visible);
  }
  function visible() {
    if (!document.hidden) void refresh();
  }
  function start() {
    stop();
    active = true;
    void refresh();
    close = subscribeMessages(
      () => void refresh(),
      (state) => {
        connected.value = state;
      },
    );
    timer = setInterval(() => {
      if (!document.hidden) void refresh();
    }, 15000);
    document.addEventListener('visibilitychange', visible);
  }
  return { unreadChats, unreadNotices, pendingRequests, revision, connected, start, stop, refresh };
});
