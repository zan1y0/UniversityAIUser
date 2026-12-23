<script setup lang="ts">
import { debounce } from '../composables/useClickGuard';
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import {
  MessageCircle,
  Users,
  UserPlus,
  Bell,
  Search,
  Smile,
  Send,
  ChevronLeft,
  MoreHorizontal,
  X,
  Check,
} from 'lucide-vue-next';
import {
  messagesApi,
  type Person,
  type FriendRequest,
  type Conversation,
  type ChatMessage,
  type GroupConversation,
  type GroupMessage,
  type GroupSummary,
  type TeachingNotice,
} from '../api/messages';
import { useAppStore } from '../stores/app';
import { useMessagesStore } from '../stores/messages';
import {
  insertChatMessage,
  insertGroupChatMessage,
  laterCursor,
  mergeChatHistory,
  unconfirmedQueued,
} from '../realtime/chat-state';

const app = useAppStore(),
  inbox = useMessagesStore(),
  router = useRouter();
const tab = ref<'chats' | 'contacts'>('chats');
const panel = ref<'empty' | 'chat' | 'group' | 'requests' | 'notices'>('empty');
const friends = ref<Person[]>([]),
  requests = ref<FriendRequest[]>([]);
const conversations = computed<Conversation[]>(() => inbox.conversations);
const groupConversations = computed<GroupConversation[]>(() => inbox.groups);
const notices = ref<TeachingNotice[]>([]),
  history = ref<ChatMessage[]>([]);
const groupHistory = ref<GroupMessage[]>([]),
  groupMore = ref(false),
  groupInfo = ref<GroupSummary | null>(null);
const selected = ref<Person | null>(null),
  selectedGroup = ref<GroupConversation | null>(null),
  historyMore = ref(false),
  noticesMore = ref(false),
  peerReadId = ref(0);
const currentGroup = computed(
  () => inbox.groups.find((item) => item.id === selectedGroup.value?.id) || selectedGroup.value,
);
const isFriend = ref(false),
  filter = ref(''),
  draft = ref(''),
  groupDraft = ref(''),
  error = ref(''),
  loading = ref(false),
  busy = ref(false);
const stream = ref<HTMLElement>(),
  showEmoji = ref(false),
  showMenu = ref(false);
const addDialog = ref<HTMLDialogElement>(),
  deleteDialog = ref<HTMLDialogElement>(),
  groupDialog = ref<HTMLDialogElement>();
const groupName = ref(''),
  groupInvitees = ref<string[]>([]);
const query = ref(''),
  greeting = ref('你好，我想添加你为好友。'),
  searchResults = ref<Person[]>([]),
  searched = ref(false);
const searchBusy = ref(false),
  searchingError = ref('');
const emoji = ['😀', '😊', '👍', '❤️', '🎉', '🙏', '💪', '📚', '✅', '🌹', '🤔', '加油！'];
const shownFriends = computed(() =>
  friends.value.filter((p) => p.displayName.toLowerCase().includes(filter.value.toLowerCase())),
);
const shownChats = computed(() =>
  conversations.value.filter((p) =>
    p.displayName.toLowerCase().includes(filter.value.toLowerCase()),
  ),
);
const shownGroups = computed(() =>
  groupConversations.value.filter((group) =>
    group.name.toLowerCase().includes(filter.value.toLowerCase()),
  ),
);
const visiblePending = computed(() =>
  unconfirmedQueued(inbox.queued, history.value, selected.value?.id, app.user?.id || ''),
);
const visibleGroupPending = computed(() =>
  unconfirmedQueued(
    inbox.queued.filter((entry) => entry.kind === 'group'),
    groupHistory.value,
    selectedGroup.value?.id,
    app.user?.id || '',
  ),
);
const requestStatus = { pending: '等待验证', accepted: '已添加', rejected: '已拒绝' };
let disposed = false,
  selection = 0,
  refreshing = false,
  rerun = false;
const describe = (failure: unknown) =>
  failure instanceof Error ? failure.message : '加载失败，请稍后重试';
function time(value: string) {
  return new Date(value).toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}
function badge(value: number) {
  return value > 99 ? '99+' : String(value);
}
function nearBottom() {
  const el = stream.value;
  return !el || el.scrollHeight - el.scrollTop - el.clientHeight < 90;
}
// 记录用户是否主动离开底部：历史/刷新请求在途时用户已向上翻阅，完成后就不再强制拉回底部。
let awayFromBottom = false;
async function bottom() {
  await nextTick();
  awayFromBottom = false;
  stream.value?.scrollTo({ top: stream.value.scrollHeight });
}
function onStreamScroll() {
  awayFromBottom = !nearBottom();
  readDisplayed().catch((f) => (error.value = describe(f)));
}
function onGroupStreamScroll() {
  awayFromBottom = !nearBottom();
  readDisplayedGroup().catch((f) => (error.value = describe(f)));
}
function mergeGroupHistory(incoming: GroupMessage[]) {
  for (const message of incoming) insertGroupChatMessage(groupHistory.value, message);
}
async function readDisplayedGroup() {
  await nextTick();
  const groupId = selectedGroup.value?.id,
    last = groupHistory.value.at(-1)?.id;
  if (disposed || document.hidden || panel.value !== 'group' || !groupId || !last || !nearBottom())
    return;
  await inbox.markGroupRead(groupId, last);
}
async function readDisplayed() {
  // 等视图把新消息渲染进 DOM、自动滚动完成后再判断“已展示到可读范围”。
  await nextTick();
  const peer = selected.value?.id,
    last = history.value.at(-1)?.id;
  if (disposed || document.hidden || panel.value !== 'chat' || !peer || !last || !nearBottom()) return;
  // 不以“未读数是否大于 0”决定是否提交：抵边即为已展示，游标由 Store 单调推进并合并并发请求。
  await inbox.markRead(peer, last);
}
async function loadChat(older = false, scroll = false) {
  const peer = selected.value?.id,
    ticket = selection;
  if (!peer) return;
  const previousLast = history.value.at(-1)?.id || 0,
    firstLoad = !history.value.length;
  const oldHeight = stream.value?.scrollHeight || 0,
    oldTop = stream.value?.scrollTop || 0;
  const result = await messagesApi.history(peer, older ? history.value[0]?.id : undefined);
  if (disposed || ticket !== selection) return;
  // 断线期间超过一页的新消息也需要完整补取，避免中间记录出现空缺。
  if (!older && previousLast) {
    let cursor = result.items[0]?.id,
      more = result.hasMore;
    while (cursor && cursor > previousLast && more) {
      const page = await messagesApi.history(peer, cursor);
      if (disposed || ticket !== selection) return;
      result.items.unshift(...page.items);
      cursor = page.items[0]?.id;
      more = page.hasMore;
    }
  }
  // 按数据库 ID 去重、按 ID 升序合并；原地合并保留查询期间实时到达的正文。
  mergeChatHistory(history.value, result.items);
  if (older || firstLoad) historyMore.value = result.hasMore;
  // 刷新末页时保留已加载的历史；旧页按钮的状态由首次/向前加载决定。
  isFriend.value = result.friend;
  // 历史查询可能晚于实时“已读”事件返回：对方已读游标只能前进，不能被较旧的历史值覆盖。
  peerReadId.value = laterCursor(peerReadId.value, result.peerReadId);
  await nextTick();
  if (older && stream.value)
    stream.value.scrollTop = oldTop + stream.value.scrollHeight - oldHeight;
  else if (scroll && !awayFromBottom) await bottom();
  await readDisplayed();
}
async function loadGroupHistory(older = false, scroll = false) {
  const groupId = selectedGroup.value?.id,
    ticket = selection;
  if (!groupId) return;
  const previousLast = groupHistory.value.at(-1)?.id || 0,
    firstLoad = !groupHistory.value.length;
  const oldHeight = stream.value?.scrollHeight || 0,
    oldTop = stream.value?.scrollTop || 0;
  const result = await messagesApi.groupHistory(
    groupId,
    older ? groupHistory.value[0]?.id : undefined,
  );
  if (disposed || ticket !== selection) return;
  // 断线期间的新消息超过一页时继续补取，避免历史中间出现空档。
  if (!older && previousLast) {
    let cursor = result.items[0]?.id,
      more = result.hasMore;
    while (cursor && cursor > previousLast && more) {
      const page = await messagesApi.groupHistory(groupId, cursor);
      if (disposed || ticket !== selection) return;
      result.items.unshift(...page.items);
      cursor = page.items[0]?.id;
      more = page.hasMore;
    }
  }
  mergeGroupHistory(result.items);
  if (older || firstLoad) groupMore.value = result.hasMore;
  groupInfo.value = result.group;
  if (selectedGroup.value && result.group?.name) selectedGroup.value.name = result.group.name;
  await nextTick();
  if (older && stream.value)
    stream.value.scrollTop = oldTop + stream.value.scrollHeight - oldHeight;
  else if (scroll && !awayFromBottom) await bottom();
  await readDisplayedGroup();
}
async function refresh() {
  if (refreshing) {
    rerun = true;
    return;
  }
  refreshing = true;
  try {
    const [f, r] = await Promise.all([
      messagesApi.friends(),
      messagesApi.requests(),
      inbox.refreshConversations(),
      inbox.refreshGroups(),
    ]);
    if (disposed) return;
    friends.value = f.items;
    requests.value = r.items;
    if (
      panel.value === 'chat' &&
      selected.value &&
      !f.items.some((person) => person.id === selected.value?.id)
    ) {
      back();
      error.value = '';
      return;
    }
    if (panel.value === 'chat') await loadChat(false, nearBottom());
    if (panel.value === 'group') await loadGroupHistory(false, nearBottom());
    if (panel.value === 'notices') {
      const page = await messagesApi.notices();
      if (disposed || panel.value !== 'notices') return;
      const all = new Map(notices.value.map((n) => [n.id, n]));
      page.items.forEach((n) => all.set(n.id, n));
      notices.value = [...all.values()].sort((a, b) => b.id - a.id);
      if (notices.value.length <= page.items.length) noticesMore.value = page.hasMore;
    }
    error.value = '';
  } catch (failure) {
    if (!disposed) error.value = describe(failure);
  } finally {
    refreshing = false;
    if (rerun && !disposed) {
      rerun = false;
      void refresh();
    }
  }
}
async function openChat(person: Person) {
  selection++;
  selected.value = person;
  selectedGroup.value = null;
  groupInfo.value = null;
  groupHistory.value = [];
  panel.value = 'chat';
  inbox.activePeer = person.id;
  inbox.activeGroup = null;
  showMenu.value = false;
  history.value = [];
  historyMore.value = false;
  draft.value = '';
  peerReadId.value = 0;
  isFriend.value = friends.value.some((f) => f.id === person.id);
  awayFromBottom = false;
  error.value = '';
  loading.value = true;
  try {
    await loadChat(false, true);
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    loading.value = false;
  }
}
async function openGroup(group: GroupConversation) {
  selection++;
  selectedGroup.value = group;
  selected.value = null;
  panel.value = 'group';
  inbox.activeGroup = group.id;
  inbox.activePeer = null;
  showMenu.value = false;
  groupHistory.value = [];
  groupMore.value = false;
  groupDraft.value = '';
  groupInfo.value = null;
  awayFromBottom = false;
  error.value = '';
  loading.value = true;
  try {
    await loadGroupHistory(false, true);
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    loading.value = false;
  }
}
function back() {
  selection++;
  panel.value = 'empty';
  selected.value = null;
  selectedGroup.value = null;
  inbox.activePeer = null;
  history.value = [];
  historyMore.value = false;
  peerReadId.value = 0;
  isFriend.value = false;
  draft.value = '';
  inbox.activeGroup = null;
}
async function openNotices() {
  selection++;
  panel.value = 'notices';
  selected.value = null;
  selectedGroup.value = null;
  inbox.activePeer = null;
  inbox.activeGroup = null;
  notices.value = [];
  loading.value = true;
  try {
    const page = await messagesApi.notices();
    notices.value = page.items;
    noticesMore.value = page.hasMore;
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    loading.value = false;
  }
}
async function action(work: () => Promise<unknown>, success = '') {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await work();
    if (success) app.notify(success);
    await Promise.all([refresh(), inbox.refresh()]);
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    busy.value = false;
  }
}
function copyId() {
  void action(() => navigator.clipboard.writeText(app.user?.id || ''), '账号编号已复制');
}
function readAll() {
  void action(() => messagesApi.readAllNotices(), '通知已全部标为已读');
}
function markNotice(id: number) {
  void action(() => messagesApi.readNotice(id));
}
function respond(id: string, accept: boolean) {
  void action(() => messagesApi.respond(id, accept), accept ? '已添加好友' : '已拒绝申请');
}
async function moreHistory() {
  await action(() => loadChat(true));
}
async function moreGroupHistory() {
  await action(() => loadGroupHistory(true));
}
async function moreNotices() {
  await action(async () => {
    const page = await messagesApi.notices(notices.value.at(-1)?.id);
    notices.value.push(...page.items);
    noticesMore.value = page.hasMore;
  });
}
async function send() {
  if (!draft.value.trim() || !selected.value || !isFriend.value || draft.value.length > 2000)
    return;
  // 入队与投递都由 store 负责：页面切走、刷新或断线都不会丢，重试沿用同一 clientId。
  inbox.send(selected.value.id, draft.value);
  draft.value = '';
  showEmoji.value = false;
  await bottom();
}
async function sendGroupMessage() {
  if (!groupDraft.value.trim() || !selectedGroup.value || groupDraft.value.length > 2000) return;
  inbox.sendGroup(selectedGroup.value.id, groupDraft.value);
  groupDraft.value = '';
  await bottom();
}
function keydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    void send();
  }
}
function groupKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    void sendGroupMessage();
  }
}
function openGroupDialog() {
  groupName.value = '';
  groupInvitees.value = [];
  groupDialog.value?.showModal();
}
async function createGroup() {
  if (busy.value || !groupName.value.trim() || !groupInvitees.value.length) return;
  busy.value = true;
  error.value = '';
  try {
    const info = await messagesApi.createGroup(groupName.value.trim(), groupInvitees.value);
    groupDialog.value?.close();
    app.notify('群聊已创建');
    await inbox.refreshGroups();
    const target = inbox.groups.find((item) => item.id === info.id);
    if (target) await openGroup(target);
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    busy.value = false;
  }
}
function addFriendDialog() {
  searchResults.value = [];
  searched.value = false;
  searchingError.value = '';
  query.value = '';
  addDialog.value?.showModal();
}
let searchSequence = 0;
async function search() {
  const sequence = ++searchSequence;
  const term = query.value.trim();
  if (term.length < 3) return;
  searchBusy.value = true;
  searchingError.value = '';
  searched.value = false;
  searchResults.value = [];
  try {
    const result = await messagesApi.search(term);
    if (sequence !== searchSequence || disposed) return;
    searchResults.value = result.items;
    searched.value = true;
  } catch (failure) {
    if (sequence === searchSequence) searchingError.value = describe(failure);
  } finally {
    if (sequence === searchSequence) searchBusy.value = false;
  }
}
const delayedSearch = debounce(search, 400);
watch(query, () => {
  searchSequence++;
  delayedSearch.cancel();
  searchBusy.value = false;
  if (query.value.trim().length >= 3) delayedSearch();
  else {
    searchResults.value = [];
    searched.value = false;
  }
});
async function apply(person: Person) {
  if (busy.value) return;
  busy.value = true;
  searchingError.value = '';
  try {
    await messagesApi.apply(person.id, greeting.value);
    app.notify('好友申请已发送');
    addDialog.value?.close();
    await refresh();
  } catch (failure) {
    searchingError.value = describe(failure);
  } finally {
    busy.value = false;
  }
}
async function removeFriend() {
  const peer = selected.value?.id;
  if (!peer || busy.value) return;
  deleteDialog.value?.close();
  showMenu.value = false;
  busy.value = true;
  error.value = '';
  try {
    await messagesApi.removeFriend(peer);
    inbox.forgetPeer(peer);
    if (selected.value?.id === peer) back();
    app.notify('已删除好友');
    await Promise.all([refresh(), inbox.refresh()]);
  } catch (failure) {
    error.value = describe(failure);
  } finally {
    busy.value = false;
  }
}
async function openTask(notice: TeachingNotice) {
  await action(async () => {
    await router.push({
      path: app.user?.activeRole === 'TEACHER' ? '/teacher' : '/teaching/tasks/' + encodeURIComponent(notice.taskId),
      query: app.user?.activeRole === 'TEACHER' ? { taskId: notice.taskId } : {},
    });
    if (!notice.read) await messagesApi.readNotice(notice.id);
  });
}
function visible() {
  if (!document.hidden) {
    void refresh();
    void readDisplayed().catch((f) => {
      error.value = describe(f);
    });
    void readDisplayedGroup().catch((f) => {
      error.value = describe(f);
    });
  }
}
watch(
  () => inbox.revision,
  () => {
    if (!document.hidden) void refresh();
  },
);
const stopMessageHook = inbox.onMessage((message) => {
  // 会话展示名由 Store 首次建立会话时补齐；这里只处理当前打开的窗口。
  const peer = selected.value?.id;
  if (disposed || !peer) return;
  if (message.senderId !== peer && message.recipientId !== peer) return;
  // 正文去重按数据库 ID，clientId 只在同一发送者内生效：不同发送者可以复用同一 clientId。
  const stick = nearBottom();
  if (!insertChatMessage(history.value, message)) return;
  void nextTick().then(async () => {
    if (stick) await bottom();
    // 只有真正贴底展示后才推进已读；向上翻阅时不误读。
    void readDisplayed().catch(() => undefined);
  });
});
const stopGroupMessageHook = inbox.onGroupMessage((message, group) => {
  const groupId = selectedGroup.value?.id;
  if (disposed || !groupId || message.groupId !== groupId) return;
  if (group?.name && selectedGroup.value) selectedGroup.value.name = group.name;
  const stick = nearBottom();
  if (!insertGroupChatMessage(groupHistory.value, message)) return;
  void nextTick().then(async () => {
    if (stick) await bottom();
    void readDisplayedGroup().catch(() => undefined);
  });
});
const stopReadHook = inbox.onRead((peerId, lastReadId, readerId) => {
  // readerId 是本人的事件表示“我在其它设备读过该会话”，未读清零由 Store 处理；
  // 这里只接收对方的阅读回执，避免把自己的阅读当成对方已读。
  if (readerId === app.user?.id) return;
  if (selected.value?.id === peerId) peerReadId.value = Math.max(peerReadId.value, lastReadId);
});
const stopSyncHook = inbox.onSync(() => {
  if (!disposed) void refresh();
});
const stopFriendRemovedHook = inbox.onFriendRemoved((peerId) => {
  if (!disposed && selected.value?.id === peerId) back();
});
onMounted(async () => {
  await refresh();
  document.addEventListener('visibilitychange', visible);
});
onUnmounted(() => {
  delayedSearch.cancel();
  searchSequence++;
  disposed = true;
  selection++;
  inbox.activePeer = null;
  inbox.activeGroup = null;
  stopMessageHook();
  stopGroupMessageHook();
  stopReadHook();
  stopSyncHook();
  stopFriendRemovedHook();
  document.removeEventListener('visibilitychange', visible);
});
</script>

<template>
  <div class="messenger" :class="{ 'panel-open': panel !== 'empty' }">
    <aside class="message-rail" aria-label="消息功能">
      <span class="rail-avatar" :title="app.displayName">{{ app.displayName[0] }}</span>
      <button
        :class="{ active: tab === 'chats' }"
        aria-label="聊天"
        @click="
          tab = 'chats';
          back();
        "
      >
        <MessageCircle :size="24" /><i v-if="inbox.unreadChats" class="rail-dot"></i>
      </button>
      <button
        :class="{ active: tab === 'contacts' }"
        aria-label="通讯录"
        @click="
          tab = 'contacts';
          back();
        "
      >
        <Users :size="24" /><i v-if="inbox.pendingRequests" class="rail-dot"></i>
      </button>
      <span
        class="rail-bottom"
        :title="
          inbox.connected
            ? `消息实时更新中 · 本机连接 ${inbox.connections}`
            : '连接恢复中，消息会自动重发'
        "
        ><i :class="{ online: inbox.connected }"></i
      ></span>
    </aside>
    <aside class="message-list">
      <header class="list-header">
        <h2>{{ tab === 'chats' ? '我的消息' : '通讯录' }}</h2>
        <div class="list-header-actions">
          <button
            v-if="tab === 'chats'"
            aria-label="发起群聊"
            title="发起群聊"
            @click="openGroupDialog"
          >
            <Users :size="20" />
          </button>
          <button aria-label="添加好友" title="添加好友" @click="addFriendDialog">
            <UserPlus :size="20" />
          </button>
        </div>
      </header>
      <label class="list-search"
        ><Search :size="15" /><input
          v-model="filter"
          placeholder="搜索联系人"
          aria-label="搜索联系人"
      /></label>
      <div class="list-scroll">
        <button class="contact-row" :class="{ chosen: panel === 'notices' }" @click="openNotices">
          <span class="contact-avatar notice-avatar"><Bell :size="24" /></span
          ><span class="row-copy"
            ><strong>教学通知</strong><small>任务发布、作业提交与批改</small></span
          ><b v-if="inbox.unreadNotices" class="count">{{ badge(inbox.unreadNotices) }}</b>
        </button>
        <button
          v-if="tab === 'contacts'"
          class="contact-row"
          :class="{ chosen: panel === 'requests' }"
          @click="
            selection++;
            panel = 'requests';
            selected = null;
          "
        >
          <span class="contact-avatar request-avatar"><UserPlus :size="24" /></span
          ><span class="row-copy"><strong>新的朋友</strong><small>好友申请与验证</small></span
          ><b v-if="inbox.pendingRequests" class="count">{{ badge(inbox.pendingRequests) }}</b>
        </button>
        <template v-if="tab === 'chats'">
          <template v-if="shownGroups.length">
            <p class="list-label">群聊 · {{ shownGroups.length }}</p>
            <button
              v-for="group in shownGroups"
              :key="group.id"
              class="contact-row"
              :class="{ chosen: panel === 'group' && selectedGroup?.id === group.id }"
              @click="openGroup(group)"
            >
              <span class="contact-avatar group-avatar"><Users :size="20" /></span
              ><span class="row-copy"
                ><strong>{{ group.name }}</strong
                ><small>{{ group.content || '群聊已创建，开始聊天吧' }}</small></span
              ><span class="row-tail"
                ><time>{{ time(group.createdAt) }}</time
                ><b v-if="group.unread" class="count">{{ badge(group.unread) }}</b></span
              >
            </button>
          </template>
          <p class="list-label">最近聊天</p>
          <button
            v-for="person in shownChats"
            :key="person.id"
            class="contact-row"
            :class="{ chosen: panel === 'chat' && selected?.id === person.id }"
            @click="openChat(person)"
          >
            <span class="contact-avatar">{{ person.displayName[0] }}</span
            ><span class="row-copy"
              ><strong>{{ person.displayName }}</strong
              ><small>{{ person.content }}</small></span
            ><span class="row-tail"
              ><time>{{ time(person.createdAt) }}</time
              ><b v-if="person.unread" class="count">{{ badge(person.unread) }}</b></span
            >
          </button>
          <div v-if="!shownChats.length && !shownGroups.length" class="list-empty">
            {{ filter ? '没有匹配的会话' : '还没有聊天记录'
            }}<button v-if="!filter" @click="tab = 'contacts'">去通讯录找好友聊天</button>
          </div>
        </template>
        <template v-else>
          <p class="list-label">我的好友 · {{ friends.length }}</p>
          <button
            v-for="person in shownFriends"
            :key="person.id"
            class="contact-row"
            :class="{ chosen: selected?.id === person.id }"
            @click="openChat(person)"
          >
            <span class="contact-avatar">{{ person.displayName[0] }}</span
            ><span class="row-copy"
              ><strong>{{ person.displayName }}</strong
              ><small>点击开始聊天</small></span
            >
          </button>
          <div v-if="!shownFriends.length" class="list-empty">
            {{ filter ? '没有匹配的好友' : '暂无好友' }}
          </div>
        </template>
      </div>
      <footer class="list-footer">
        我的账号编号 <button title="点击复制账号编号" @click="copyId()">点击复制</button>
      </footer>
    </aside>

    <section class="message-panel" aria-label="对话与通知">
      <div v-if="error" class="message-error" role="alert">
        {{ error }} <button @click="refresh">重试</button
        ><button aria-label="关闭提示" @click="error = ''"><X :size="15" /></button>
      </div>
      <div v-if="inbox.roleRevoked" class="message-error" role="alert">
        当前角色暂不可使用站内消息，切换角色后会自动恢复实时连接。
      </div>
      <div v-if="inbox.linkBlocked" class="message-error" role="alert">
        实时通道被反向代理拦截：{{ inbox.linkBlocked }}。消息仍可通过列表刷新读取，代理补上
        Upgrade/Connection 转发后会自动恢复。
      </div>
      <p
        v-if="panel === 'chat' && !inbox.connected && !inbox.roleRevoked && !inbox.linkBlocked"
        class="loading-text"
        role="status"
      >
        实时连接恢复中，失败消息会自动重试。
      </p>
      <template v-if="panel !== 'empty'">
        <header class="panel-header">
          <button class="back-button" aria-label="返回消息列表" @click="back">
            <ChevronLeft :size="22" />
          </button>
          <div>
            <h2>
              {{
                panel === 'chat'
                  ? selected?.displayName
                  : panel === 'group'
                    ? currentGroup?.name
                    : panel === 'requests'
                      ? '新的朋友'
                      : '教学通知'
              }}
            </h2>
            <small>{{
              panel === 'chat'
                ? (isFriend ? '好友 · 私聊' : '对方还不是你的好友') +
                  (inbox.online[selected?.id || ''] ? ' · 在线' : '')
                : panel === 'group'
                  ? `群聊 · ${groupInfo?.memberCount || currentGroup?.memberCount || 0} 人`
                  : ''
            }}</small>
          </div>
          <div class="panel-header-actions">
            <button
              v-if="panel === 'notices'"
              :disabled="busy || !inbox.unreadNotices"
              @click="readAll()"
            >
              <Check :size="16" />全部已读</button
            ><button
              v-if="panel === 'chat' && isFriend"
              aria-label="会话设置"
              @click="showMenu = !showMenu"
            >
              <MoreHorizontal :size="22" />
            </button>
            <div v-if="showMenu" class="conversation-menu">
              <button v-if="isFriend" @click="deleteDialog?.showModal()">删除好友</button>
            </div>
          </div>
        </header>
        <p v-if="loading" class="loading-text" role="status">正在加载消息…</p>
        <template v-if="panel === 'chat'">
          <div
            ref="stream"
            class="chat-stream"
            role="log"
            aria-label="聊天记录"
            @scroll="onStreamScroll"
          >
            <button v-if="historyMore" class="history-button" :disabled="busy" @click="moreHistory">
              加载更早的消息
            </button>
            <p v-if="!loading && !history.length" class="chat-hint">
              你们已成为好友，发送一句问候吧。
            </p>
            <article
              v-for="(message, index) in history"
              :key="message.id"
              class="chat-message"
              :class="{ own: message.senderId === app.user?.id }"
            >
              <time
                v-if="
                  index === 0 ||
                  Date.parse(message.createdAt) - Date.parse(history[index - 1].createdAt) > 300000
                "
                class="message-time"
                >{{ time(message.createdAt) }}</time
              >
              <div class="bubble-row">
                <span class="bubble-avatar">{{
                  (message.senderId === app.user?.id
                    ? app.displayName
                    : selected?.displayName || '?')[0]
                }}</span>
                <div class="bubble-content">
                  <p class="bubble">{{ message.content }}</p>
                  <small v-if="message.senderId === app.user?.id" class="receipt">{{
                    message.id <= peerReadId ? '已读' : '已发送'
                  }}</small>
                </div>
              </div>
            </article>
            <article
              v-for="message in visiblePending"
              :key="message.clientId"
              class="chat-message own"
            >
              <div class="bubble-row">
                <span class="bubble-avatar">{{ app.displayName[0] }}</span>
                <div class="bubble-content">
                  <p class="bubble">{{ message.content }}</p>
                  <small v-if="message.state === 'sending'" class="receipt">发送中…</small
                  ><template v-else
                    ><small class="receipt">{{ message.error || '发送失败' }}</small
                    ><button
                      v-if="message.retryable !== false"
                      class="retry-button"
                      @click="inbox.retry(message.clientId)"
                    >
                      点击重试
                    </button>
                    <small v-else class="receipt">该消息无法重试</small></template
                  >
                </div>
              </div>
            </article>
          </div>
          <div v-if="isFriend" class="chat-composer">
            <div class="composer-tools">
              <button
                aria-label="插入表情"
                :aria-expanded="showEmoji"
                @click="showEmoji = !showEmoji"
              >
                <Smile :size="23" /></button
              ><span>Enter 发送 · Shift + Enter 换行</span>
            </div>
            <div v-if="showEmoji" class="emoji-picker">
              <button
                v-for="item in emoji"
                :key="item"
                :aria-label="`插入 ${item}`"
                @click="
                  draft += item;
                  showEmoji = false;
                "
              >
                {{ item }}
              </button>
            </div>
            <textarea
              v-model="draft"
              maxlength="2000"
              placeholder="发送消息，聊聊今天的学习…"
              aria-label="消息内容"
              @keydown="keydown"
            ></textarea>
            <div class="composer-footer">
              <small>{{ draft.length }} / 2000</small
              ><button class="green-button" :disabled="!draft.trim()" @click="send">
                <Send :size="15" />发送
              </button>
            </div>
          </div>
          <div v-else class="not-friends">添加对方为好友，通过验证后即可发送消息。</div>
        </template>
        <template v-else-if="panel === 'group'">
          <div
            ref="stream"
            class="chat-stream"
            role="log"
            aria-label="群聊记录"
            @scroll="onGroupStreamScroll"
          >
            <button
              v-if="groupMore"
              class="history-button"
              :disabled="busy"
              @click="moreGroupHistory"
            >
              加载更早的消息
            </button>
            <p v-if="!loading && !groupHistory.length" class="chat-hint">
              群里还没有消息，发一句打个招呼吧。
            </p>
            <article
              v-for="(message, index) in groupHistory"
              :key="message.id"
              class="chat-message"
              :class="{ own: message.senderId === app.user?.id }"
            >
              <time
                v-if="
                  index === 0 ||
                  Date.parse(message.createdAt) - Date.parse(groupHistory[index - 1].createdAt) >
                    300000
                "
                class="message-time"
                >{{ time(message.createdAt) }}</time
              >
              <div class="bubble-row">
                <span class="bubble-avatar">{{ (message.senderName || '?')[0] }}</span>
                <div class="bubble-content">
                  <small v-if="message.senderId !== app.user?.id" class="bubble-sender">{{
                    message.senderName
                  }}</small>
                  <p class="bubble">{{ message.content }}</p>
                  <small v-if="message.senderId === app.user?.id" class="receipt">已发送</small>
                </div>
              </div>
            </article>
            <article
              v-for="message in visibleGroupPending"
              :key="message.clientId"
              class="chat-message own"
            >
              <div class="bubble-row">
                <span class="bubble-avatar">{{ app.displayName[0] }}</span>
                <div class="bubble-content">
                  <p class="bubble">{{ message.content }}</p>
                  <small v-if="message.state === 'sending'" class="receipt">发送中…</small
                  ><template v-else
                    ><small class="receipt">{{ message.error || '发送失败' }}</small
                    ><button
                      v-if="message.retryable !== false"
                      class="retry-button"
                      @click="inbox.retry(message.clientId)"
                    >
                      点击重试
                    </button>
                    <small v-else class="receipt">该消息无法重试</small></template
                  >
                </div>
              </div>
            </article>
          </div>
          <div class="chat-composer">
            <div class="composer-tools">
              <span>Enter 发送 · Shift + Enter 换行</span>
            </div>
            <textarea
              v-model="groupDraft"
              maxlength="2000"
              placeholder="发送群消息，和好友一起聊聊…"
              aria-label="群消息内容"
              @keydown="groupKeydown"
            ></textarea>
            <div class="composer-footer">
              <small>{{ groupDraft.length }} / 2000</small
              ><button
                class="green-button"
                :disabled="!groupDraft.trim()"
                @click="sendGroupMessage"
              >
                <Send :size="15" />发送
              </button>
            </div>
          </div>
        </template>
        <div v-else-if="panel === 'requests'" class="request-list">
          <p v-if="!requests.length" class="chat-hint">暂无好友申请</p>
          <article v-for="item in requests" :key="item.id" class="friend-request">
            <span class="contact-avatar">{{ item.displayName[0] }}</span>
            <div class="request-copy">
              <strong>{{ item.displayName }}</strong>
              <p>{{ item.greeting || '请求添加你为好友' }}</p>
              <small
                >{{ item.senderId === app.user?.id ? '我发出的申请' : '收到的申请' }} ·
                {{ time(item.updatedAt) }}</small
              >
            </div>
            <div
              v-if="item.status === 'pending' && item.recipientId === app.user?.id"
              class="request-actions"
            >
              <button :disabled="busy" @click="respond(item.id, false)">拒绝</button
              ><button class="green-button" :disabled="busy" @click="respond(item.id, true)">
                接受
              </button>
            </div>
            <span v-else class="request-state">{{ requestStatus[item.status] }}</span>
          </article>
        </div>
        <div v-else class="notice-list">
          <p v-if="!loading && !notices.length" class="chat-hint">
            暂无教学通知，有新的任务动态时会出现在这里。
          </p>
          <article
            v-for="item in notices"
            :key="item.id"
            class="teaching-notice"
            :class="{ unread: !item.read }"
          >
            <time>{{ time(item.createdAt) }}</time>
            <div class="notice-card">
              <div class="notice-card-heading">
                <span><Bell :size="18" />{{ item.title }}</span
                ><b v-if="!item.read" class="unread-dot" aria-label="未读"></b>
              </div>
              <p>{{ item.content }}</p>
              <small>来自 {{ item.actorName }}</small>
              <footer>
                <button :disabled="busy" @click="openTask(item)">查看任务 <span>→</span></button
                ><button v-if="!item.read" :disabled="busy" @click="markNotice(item.id)">
                  标为已读</button
                ><span v-else>已读</span>
              </footer>
            </div>
          </article>
          <button v-if="noticesMore" class="history-button" :disabled="busy" @click="moreNotices">
            加载更早的通知
          </button>
        </div>
      </template>
    </section>

    <dialog ref="addDialog" class="message-dialog">
      <form @submit.prevent="search">
        <header>
          <h2>添加好友</h2>
          <button type="button" aria-label="关闭添加好友" @click="addDialog?.close()">
            <X :size="20" />
          </button>
        </header>
        <p>通过完整邮箱或用户 ID 找到你的朋友。</p>
        <label
          >邮箱 / 用户 ID
          <div class="friend-search">
            <input
              v-model="query"
              required
              minlength="3"
              maxlength="254"
              placeholder="输入对方的邮箱或 ID"
            /><button class="green-button" :disabled="searchBusy">
              {{ searchBusy ? '查找中…' : '查找' }}
            </button>
          </div></label
        >
        <p v-if="searchingError" class="dialog-error" role="alert">{{ searchingError }}</p>
        <p v-if="searched && !searchResults.length">没有找到用户，请核对完整邮箱或用户 ID。</p>
        <label v-if="searchResults.some((p) => !p.friend)"
          >验证信息<textarea v-model="greeting" maxlength="200" rows="2"></textarea>
        </label>
        <article v-for="person in searchResults" :key="person.id" class="search-person">
          <span class="contact-avatar">{{ person.displayName[0] }}</span>
          <div>
            <strong>{{ person.displayName }}</strong
            ><small>{{ person.id }}</small>
          </div>
          <span v-if="person.friend">已是好友</span
          ><button
            v-else
            type="button"
            class="green-button"
            :disabled="busy"
            @click="apply(person)"
          >
            添加
          </button>
        </article>
      </form>
    </dialog>
    <dialog ref="deleteDialog" class="message-dialog">
      <header>
        <h2>删除好友</h2>
        <button aria-label="关闭删除确认" @click="deleteDialog?.close()"><X :size="20" /></button>
      </header>
      <p>删除「{{ selected?.displayName }}」后将无法继续发送消息。已有聊天记录会保留。</p>
      <footer>
        <button @click="deleteDialog?.close()">取消</button
        ><button class="danger-button" :disabled="busy" @click="removeFriend">删除好友</button>
      </footer>
    </dialog>
    <dialog ref="groupDialog" class="message-dialog">
      <form @submit.prevent="createGroup">
        <header>
          <h2>发起群聊</h2>
          <button type="button" aria-label="关闭发起群聊" @click="groupDialog?.close()">
            <X :size="20" />
          </button>
        </header>
        <p>填写群名称并选择好友，创建后群成员即可实时聊天。</p>
        <label
          >群名称
          <input
            v-model="groupName"
            required
            maxlength="60"
            placeholder="例如：高数冲刺小组"
          />
        </label>
        <p class="group-pick-label">选择好友（已选 {{ groupInvitees.length }} 人）</p>
        <div v-if="friends.length" class="group-members">
          <label v-for="person in friends" :key="person.id" class="group-member-option">
            <input v-model="groupInvitees" type="checkbox" :value="person.id" />
            <span class="contact-avatar">{{ person.displayName[0] }}</span>
            <span>{{ person.displayName }}</span>
          </label>
        </div>
        <p v-else>暂无好友，请先添加好友后再发起群聊。</p>
        <footer>
          <button type="button" @click="groupDialog?.close()">取消</button
          ><button
            class="green-button"
            :disabled="busy || !groupName.trim() || !groupInvitees.length"
          >
            {{ busy ? '创建中…' : '创建群聊' }}
          </button>
        </footer>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.messenger {
  display: grid;
  grid-template-columns: 64px 280px minmax(0, 1fr);
  flex: 1;
  width: 100%;
  height: 100%;
  min-height: 0;
  border: 0;
  border-radius: 0;
  overflow: hidden;
  background: #f5f5f5;
  box-shadow: none;
  font-size: 14px;
  color: #2d2a26;
}
.messenger button {
  cursor: pointer;
  font: inherit;
  border: 0;
  background: transparent;
  color: inherit;
}
.messenger button:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}
.messenger button:focus-visible,
.messenger input:focus-visible,
.messenger textarea:focus-visible {
  outline: 2px solid #69a440;
  outline-offset: 2px;
}
.message-rail {
  background: #322f29;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 20px;
  padding: 24px 0;
  color: #a59f95;
}
.rail-avatar {
  width: 36px;
  height: 36px;
  background: #dfdad5;
  border-radius: 7px;
  display: grid;
  place-items: center;
  color: #585146;
  font-weight: 600;
  margin-bottom: 12px;
}
.message-rail button {
  position: relative;
  padding: 8px;
  color: #b3afa7;
}
.message-rail button.active {
  color: #98c07c;
}
.rail-dot {
  position: absolute;
  width: 8px;
  height: 8px;
  background: #fb5d5d;
  border-radius: 50%;
  right: 3px;
  top: 5px;
}
.rail-bottom {
  margin-top: auto;
}
.rail-bottom i {
  display: block;
  width: 8px;
  height: 8px;
  background: #dba74b;
  border-radius: 50%;
}
.rail-bottom i.online {
  background: #85b066;
}
.message-list {
  display: flex;
  flex-direction: column;
  background: #eeeeed;
  border-right: 1px solid #e2e1de;
  min-width: 0;
}
.list-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 22px 18px 12px;
}
.list-header h2 {
  margin: 0;
  font-size: 18px;
}
.list-header button {
  padding: 4px;
}
.list-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.group-avatar {
  background: #dfe8f0;
  color: #5e7890;
}
.group-members {
  max-height: 260px;
  overflow-y: auto;
  display: grid;
  gap: 8px;
  margin: 10px 0;
}
.group-member-option {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px;
  border-radius: 6px;
  background: #f7f6f4;
  cursor: pointer;
}
.group-member-option input {
  width: auto;
  margin: 0;
}
.group-member-option .contact-avatar {
  width: 32px;
  height: 32px;
  font-size: 14px;
}
.group-pick-label {
  margin-top: 12px;
  font-size: 12px;
  color: #8f8a83;
}
.list-search {
  margin: 0 16px 18px;
  display: flex;
  align-items: center;
  gap: 7px;
  background: #e1e0de;
  padding: 8px 10px;
  border-radius: 6px;
  color: #888;
}
.list-search input {
  width: 100%;
  min-width: 0;
  border: 0;
  background: transparent;
  outline: 0;
  font-size: 12px;
  padding: 0;
  box-shadow: none;
}
.list-scroll {
  overflow-y: auto;
  flex: 1;
}
.contact-row {
  width: 100%;
  display: flex;
  gap: 11px;
  align-items: center;
  text-align: left;
  padding: 15px 16px;
  min-height: 76px;
}
.contact-row:hover {
  background: #e2e1e0;
}
.contact-row.chosen {
  background: #dcdbd9;
}
.contact-avatar {
  width: 43px;
  height: 43px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: #ebdcd3;
  color: #6a6359;
  font-size: 19px;
}
.notice-avatar {
  background: #e4b15f;
  color: #fff;
}
.request-avatar {
  background: #8ba677;
  color: #fff;
}
.row-copy {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.row-copy strong {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.row-copy small {
  color: #9a9792;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
}
.row-tail {
  align-self: flex-start;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
}
.row-tail time {
  font-size: 10px;
  color: #999;
  max-width: 66px;
  white-space: nowrap;
  overflow: hidden;
}
.count {
  min-width: 18px;
  height: 18px;
  display: inline-grid;
  place-items: center;
  padding: 0 5px;
  background: #ee5353;
  color: white;
  border-radius: 12px;
  font-size: 11px;
  font-weight: 500;
}
.list-label {
  color: #9f9c96;
  font-size: 11px;
  margin: 18px 18px 8px;
}
.list-empty {
  text-align: center;
  color: #aaa6a0;
  font-size: 12px;
  padding: 30px 16px;
}
.list-empty button {
  display: block;
  margin: 12px auto;
  color: #669148;
}
.list-footer {
  font-size: 10px;
  color: #9e9a94;
  padding: 12px 16px;
  border-top: 1px solid #e2e1e0;
}
.list-footer button {
  display: block;
  font-size: 10px;
  margin-top: 4px;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
}
.message-panel {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  position: relative;
  background: #f5f5f5;
}
.green-button {
  background: #6ea645 !important;
  color: #fff !important;
  border-radius: 5px;
  padding: 8px 17px !important;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
.panel-header {
  padding: 18px 26px;
  border-bottom: 1px solid #e5e5e5;
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 79px;
}
.panel-header h2 {
  font-size: 18px;
  font-weight: 500;
  margin: 0 0 4px;
}
.panel-header small {
  font-size: 11px;
  color: #999;
}
.panel-header-actions {
  margin-left: auto;
  position: relative;
}
.panel-header-actions > button {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #777;
}
.conversation-menu {
  position: absolute;
  right: 0;
  top: 30px;
  width: 120px;
  z-index: 4;
  padding: 8px;
  background: #fff;
  box-shadow: 0 4px 20px #0002;
  border-radius: 6px;
}
.conversation-menu button {
  width: 100%;
  padding: 9px;
  color: #c94d4d;
}
.back-button {
  display: none;
}
.chat-stream {
  overflow-y: auto;
  flex: 1;
  padding: 16px 28px 24px;
  overscroll-behavior: contain;
}
.history-button {
  display: block;
  margin: 8px auto 20px;
  color: #9c7c69 !important;
  font-size: 12px !important;
}
.chat-hint {
  color: #aca9a4;
  text-align: center;
  font-size: 12px;
  margin: 32px 12px;
}
.chat-message {
  margin: 0 0 18px;
}
.message-time {
  display: block;
  color: #aaa7a3;
  text-align: center;
  font-size: 11px;
  margin: 16px 0;
}
.bubble-row {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.bubble-avatar {
  width: 35px;
  height: 35px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  background: #ebded6;
  color: #806758;
  border-radius: 6px;
}
.bubble-content {
  max-width: 76%;
  min-width: 0;
}
.bubble-sender {
  display: block;
  margin-bottom: 4px;
  color: #8d8880;
  font-size: 11px;
}
.bubble {
  margin: 0;
  background: #fff;
  padding: 10px 13px;
  border: 1px solid #e9e9e9;
  border-radius: 7px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.65;
  position: relative;
}
.bubble:before {
  content: '';
  position: absolute;
  top: 13px;
  left: -5px;
  width: 8px;
  height: 8px;
  background: inherit;
  transform: rotate(45deg);
  border-left: 1px solid #e9e9e9;
  border-bottom: 1px solid #e9e9e9;
}
.own .bubble-row {
  flex-direction: row-reverse;
}
.own .bubble {
  background: #a9e989;
  border-color: #a0df7e;
}
.own .bubble:before {
  left: auto;
  right: -5px;
  border: 0;
  border-top: 1px solid #a0df7e;
  border-right: 1px solid #a0df7e;
}
.own .bubble-avatar {
  background: #e4dfd9;
  color: #839973;
}
.receipt {
  font-size: 10px;
  color: #aaa;
  display: block;
  text-align: right;
  margin-top: 5px;
}
.retry-button {
  font-size: 11px !important;
  color: #d15d51 !important;
  margin-top: 6px;
}
.chat-composer {
  position: relative;
  border-top: 1px solid #e1e1e1;
  background: #fff;
  padding: 12px 24px 14px;
}
.composer-tools {
  display: flex;
  align-items: center;
  gap: 12px;
  color: #777;
}
.composer-tools button {
  display: flex;
  padding: 2px;
}
.composer-tools span {
  margin-left: auto;
  font-size: 10px;
  color: #b7b5b1;
}
.chat-composer textarea {
  resize: none;
  width: 100%;
  height: 82px;
  border: 0;
  padding: 12px 0 0;
  background: transparent;
  outline: 0;
  box-shadow: none;
  font: inherit;
  line-height: 1.6;
}
.chat-composer textarea::placeholder {
  color: #bab7b2;
}
.composer-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 18px;
}
.composer-footer small {
  color: #b8b6b3;
  font-size: 10px;
}
.emoji-picker {
  position: absolute;
  bottom: 180px;
  left: 20px;
  background: white;
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 4px;
  padding: 12px;
  box-shadow: 0 3px 22px #0002;
  border-radius: 9px;
  z-index: 4;
}
.emoji-picker button {
  font-size: 23px;
  padding: 6px;
}
.not-friends {
  padding: 22px;
  color: #9a9792;
  text-align: center;
  border-top: 1px solid #ddd;
  font-size: 12px;
}
.not-friends button {
  color: #659345;
  margin-left: 8px;
}
.request-list,
.notice-list {
  overflow-y: auto;
  flex: 1;
  padding: 20px 28px;
}
.friend-request {
  display: flex;
  align-items: center;
  gap: 14px;
  border-bottom: 1px solid #e6e6e6;
  padding: 20px 0;
}
.request-copy {
  flex: 1;
  min-width: 0;
}
.request-copy strong {
  font-weight: 500;
}
.request-copy p {
  color: #8a8680;
  font-size: 12px;
  margin: 7px 0;
  overflow-wrap: anywhere;
}
.request-copy small {
  color: #adaaa5;
  font-size: 11px;
}
.request-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}
.request-state {
  font-size: 12px;
  color: #aaa8a4;
}
.teaching-notice {
  max-width: 540px;
  margin: 0 auto 24px;
}
.teaching-notice > time {
  display: block;
  text-align: center;
  color: #aca9a5;
  font-size: 11px;
  margin: 8px 0 14px;
}
.notice-card {
  background: white;
  border: 1px solid #e7e7e7;
  padding: 20px;
  border-radius: 9px;
}
.notice-card-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 500;
}
.notice-card-heading > span {
  display: flex;
  gap: 8px;
  align-items: center;
}
.notice-card-heading svg {
  color: #bb8b46;
}
.unread-dot {
  background: #ec6262;
  width: 7px;
  height: 7px;
  border-radius: 50%;
}
.notice-card p {
  color: #7f7b73;
  font-size: 13px;
  line-height: 1.85;
  margin: 16px 0;
  overflow-wrap: anywhere;
}
.notice-card > small {
  color: #aca8a2;
  font-size: 11px;
}
.notice-card footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-top: 1px solid #f0f0f0;
  margin-top: 18px;
  padding-top: 14px;
  font-size: 12px;
  color: #aca9a4;
}
.notice-card footer button:first-child {
  color: #6a974a;
}
.notice-card footer button span {
  margin-left: 10px;
}
.message-error {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 10px 16px;
  background: #fff0e9;
  color: #a8573e;
  font-size: 12px;
  z-index: 5;
}
.message-error button {
  color: #a8573e;
  text-decoration: underline;
  flex-shrink: 0;
}
.message-error button:last-child {
  margin-left: auto;
  display: flex;
}
.loading-text {
  font-size: 12px;
  color: #999;
  text-align: center;
  margin: 10px;
}
.message-dialog {
  width: 480px;
  max-width: calc(100vw - 32px);
  border: 0;
  border-radius: 12px;
  padding: 26px;
  color: #3c3934;
  box-shadow: 0 20px 80px #0003;
}
.message-dialog::backdrop {
  background: #15251c66;
}
.message-dialog header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 18px;
}
.message-dialog h2 {
  font-size: 19px;
  margin: 0;
}
.message-dialog p {
  font-size: 13px;
  line-height: 1.8;
  color: #8a8782;
}
.message-dialog label {
  display: block;
  font-size: 12px;
  margin: 18px 0;
  color: #726e67;
}
.message-dialog input,
.message-dialog textarea {
  font: inherit;
  padding: 11px;
  border: 1px solid #e2e0dd;
  border-radius: 5px;
  width: 100%;
  background: #fff;
  display: block;
  margin-top: 8px;
}
.friend-search {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
.friend-search input {
  margin: 0;
  min-width: 0;
  flex: 1;
}
.message-dialog .dialog-error {
  color: #bf594e;
}
.search-person {
  display: flex;
  gap: 12px;
  align-items: center;
  margin: 24px 0 0;
}
.search-person > div {
  flex: 1;
  min-width: 0;
}
.search-person small {
  display: block;
  font-size: 10px;
  color: #999;
  margin-top: 6px;
  overflow-wrap: anywhere;
}
.search-person > span:last-child {
  font-size: 12px;
  color: #999;
}
.message-dialog footer {
  display: flex;
  gap: 16px;
  justify-content: flex-end;
  margin-top: 24px;
}
.danger-button {
  background: #d85858 !important;
  color: #fff !important;
  padding: 9px 16px !important;
  border-radius: 5px;
}
@media (min-width: 1450px) {
  .messenger {
    grid-template-columns: 68px 310px minmax(0, 1fr);
  }
}
@media (max-width: 1100px) {
  .messenger {
    grid-template-columns: 56px 235px minmax(0, 1fr);
  }
  .contact-row {
    padding: 13px 12px;
    gap: 9px;
  }
  .row-tail time {
    display: none;
  }
  .chat-stream {
    padding: 14px 18px;
  }
  .panel-header {
    padding: 16px 20px;
  }
  .bubble-content {
    max-width: 82%;
  }
}
@media (max-width: 760px) {
  .messenger {
    grid-template-columns: 52px minmax(0, 1fr);
  }
  .message-panel {
    display: none;
  }
  .messenger.panel-open {
    grid-template-columns: 1fr;
  }
  .panel-open .message-rail,
  .panel-open .message-list {
    display: none;
  }
  .panel-open .message-panel {
    display: flex;
  }
  .back-button {
    display: flex;
    padding: 4px 8px 4px 0 !important;
  }
  .panel-header {
    padding: 16px;
  }
  .chat-stream {
    padding: 12px 16px;
  }
  .chat-composer {
    padding: 10px 16px;
  }
  .composer-tools span {
    font-size: 9px;
  }
  .request-list,
  .notice-list {
    padding: 12px 16px;
  }
  .friend-request {
    flex-wrap: wrap;
  }
  .request-copy {
    flex-basis: calc(100% - 70px);
  }
  .request-actions,
  .request-state {
    margin-left: 57px;
  }
  .message-rail {
    gap: 14px;
    padding-top: 18px;
  }
  .list-header {
    padding-top: 20px;
  }
  .list-empty {
    padding-top: 40px;
  }
  .message-dialog {
    padding: 22px;
  }
  .bubble-content {
    max-width: 78%;
  }
}

/* 温和陪伴感 · 消息中心 */
.messenger {
  height: 100%;
  flex: 1;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  background: #fbf7f0;
  color: #3b352c;
}
.message-rail {
  background: #fffdf9;
  border-right: 1px solid #f2e8db;
  color: #9a8b79;
  gap: 8px;
  padding: 18px 10px;
}
.message-rail button {
  color: #a2937f;
  border-radius: 16px;
  width: 46px;
  height: 46px;
}
.message-rail button:hover {
  background: #faf1e8;
  color: #a57051;
}
.message-rail button.active {
  color: #8a5540;
  background: #f6e9de;
  border-radius: 16px;
}
.rail-avatar,
.contact-avatar {
  background: linear-gradient(150deg, #f5e8dc, #efdac9);
  color: #8a5540;
  border-radius: 14px;
  font-weight: 600;
}
.message-list {
  background: #fffdf9;
  border-right: 1px solid #f2e8db;
  border-color: #f2e8db;
}
.message-panel,
.chat-stream {
  background: #fdf8f1;
}
.list-search {
  background: #f8f1e7;
  border: 1px solid #f0e2d3;
  border-radius: 999px;
  padding: 9px 14px;
}
.list-header h2,
.panel-header h2 {
  font-size: 18px;
  font-weight: 650;
  letter-spacing: -0.2px;
  color: #38332c;
}
.panel-header {
  border-bottom: 1px solid #f2e8db;
  min-height: 84px;
}
.contact-row {
  border-radius: 16px;
  margin: 2px 8px;
}
.contact-row:hover {
  background: #fbf3ea;
}
.contact-row.chosen {
  background: #f7ece2;
  box-shadow: inset 3px 0 0 #a57051;
}
.row-copy strong,
.bubble-content {
  font-size: 14.5px;
}
.row-copy small,
.panel-header small {
  font-size: 12.5px;
  color: #9a8b79;
}
.bubble {
  background: #fffdf9;
  border: 1px solid #f0e4d6;
  border-radius: 18px;
  padding: 11px 15px;
  box-shadow: 0 8px 20px -18px rgba(120, 92, 68, 0.6);
}
.messenger .green-button,
.messenger .send-button {
  background: linear-gradient(180deg, #b07b5a, #955f43);
  color: #fff;
  border-radius: 999px;
  padding: 9px 20px;
  font-weight: 600;
  box-shadow: 0 10px 20px -12px rgba(138, 85, 64, 0.8);
}
.messenger .green-button:hover:not(:disabled),
.messenger .send-button:hover:not(:disabled) {
  background: linear-gradient(180deg, #b98a6b, #8a5540);
}
.own .bubble {
  background: #f7e8db;
  border-color: #efd9c7;
}
.own .bubble:before {
  border-color: #efd9c7;
}
.own .bubble-avatar {
  background: linear-gradient(150deg, #f3e3d4, #eed7c3);
  color: #8a5540;
}
@media (max-width: 760px) {
  .messenger {
    height: 100%;
    border-radius: 0;
  }
}
</style>
