<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useMessagesStore } from '../stores/messages';
import type {
  MsgChat,
  MsgConversation,
  MsgFriendRequest,
  MsgHistory,
  MsgSearchPerson,
} from '../api/generated';

const store = useMessagesStore();

const tabs = [
  { value: 'chats', label: '会话' },
  { value: 'friends', label: '通讯录' },
  { value: 'requests', label: '好友申请' },
  { value: 'notices', label: '教学通知' },
] as const;
type Tab = (typeof tabs)[number]['value'];

const tab = ref<Tab>('chats');
const errorText = ref('');
const notice = ref('');

const activeId = ref('');
const activeName = ref('');
const history = ref<MsgHistory | null>(null);
const chatMessages = ref<MsgChat[]>([]);
const draft = ref('');

const keyword = ref('');
const searchResults = ref<MsgSearchPerson[]>([]);
const greeting = ref('');
const searching = ref(false);

const sortedChats = computed(() =>
  [...chatMessages.value].sort((a, b) => a.id - b.id),
);
const pendingCount = computed(
  () => store.requests.filter((request) => request.status === 'pending').length,
);

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function clock(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleString('zh-CN', { hour12: false, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });
}

function switchTab(value: Tab) {
  tab.value = value;
  errorText.value = '';
  if (value === 'friends') void store.loadFriends();
  if (value === 'requests') void store.loadRequests();
  if (value === 'notices') void store.loadNotices(true);
}

async function openChat(conversation: MsgConversation) {
  errorText.value = '';
  activeId.value = conversation.id;
  activeName.value = conversation.displayName;
  try {
    history.value = await execute('msg009', {
      path: { id: conversation.id },
      query: { limit: 30 },
    });
    chatMessages.value = history.value.items;
    const lastId = Math.max(0, ...chatMessages.value.map((item) => item.id));
    if (lastId)
      await execute('msg011', { path: { id: conversation.id }, body: { lastReadId: lastId } });
    await store.refreshAll();
  } catch (error) {
    errorText.value = msg(error, '会话读取失败，请稍后重试');
  }
}

async function reloadChat() {
  if (!activeId.value) return;
  await openChat({
    id: activeId.value,
    displayName: activeName.value,
    content: '',
    createdAt: new Date().toISOString(),
    lastId: 0,
    unread: 0,
  });
}

async function send() {
  const content = draft.value.trim();
  if (!content || !activeId.value) return;
  notice.value = '正在发送…';
  try {
    const sent = await execute('msg010', {
      path: { id: activeId.value },
      body: { clientId: crypto.randomUUID(), content },
    });
    chatMessages.value = [...chatMessages.value, sent];
    draft.value = '';
    notice.value = '';
    await store.loadConversations();
  } catch (error) {
    errorText.value = msg(error, '发送失败，请稍后重试');
    notice.value = '';
  }
}

async function searchPeople() {
  const q = keyword.value.trim();
  if (q.length < 3) {
    errorText.value = '至少输入 3 个字符的完整邮箱或用户 ID。';
    return;
  }
  searching.value = true;
  errorText.value = '';
  try {
    searchResults.value = (await execute('msg002', { query: { q } })).items;
    if (!searchResults.value.length) errorText.value = '没有找到匹配的同学。';
  } catch (error) {
    searchResults.value = [];
    errorText.value = msg(error, '查找失败，请稍后重试');
  } finally {
    searching.value = false;
  }
}

async function apply(person: MsgSearchPerson) {
  try {
    await execute('msg006', {
      body: {
        userId: person.id,
        ...(greeting.value.trim() ? { greeting: greeting.value.trim() } : {}),
      },
    });
    notice.value = `已向 ${person.displayName} 发出好友申请`;
    await store.loadRequests();
  } catch (error) {
    errorText.value = msg(error, '申请发送失败，可能是重复申请');
  }
}

async function removeFriend(person: { id: string; displayName: string }) {
  try {
    await execute('msg004', { path: { id: person.id } });
    notice.value = `已删除好友 ${person.displayName}，历史消息保留`;
    await store.loadFriends();
    await store.loadConversations();
  } catch (error) {
    errorText.value = msg(error, '删除好友失败');
  }
}

async function respond(request: MsgFriendRequest, accept: boolean) {
  try {
    await execute('msg007', { path: { id: request.id }, body: { accept } });
    notice.value = accept ? '已接受好友申请' : '已拒绝好友申请';
    await store.loadRequests();
    await store.loadOverview();
  } catch (error) {
    errorText.value = msg(error, '处理申请失败');
  }
}

async function readNotice(id: number) {
  try {
    await execute('msg013', { path: { id } });
    await store.loadNotices(true);
    await store.loadOverview();
  } catch (error) {
    errorText.value = msg(error, '标记已读失败');
  }
}

async function readAll() {
  try {
    await execute('msg014', {});
    notice.value = '教学通知已全部标记为已读';
    await store.loadNotices(true);
    await store.loadOverview();
  } catch (error) {
    errorText.value = msg(error, '全部已读失败');
  }
}

onMounted(async () => {
  await store.refreshAll();
  store.connect();
  await store.loadNotices(true);
});
onUnmounted(() => store.disconnect());
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>消息中心<span class="strip-sep">·</span>好友与通知
      <span class="strip-sep">·</span>{{ store.connected ? '实时连接' : '定时同步' }}
    </div>
    <div class="strip-right">{{ notice || `${store.unreadTotal} 条待处理` }}</div>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>未读私聊</span>
      <b>{{ store.unreadChats }}<small>条</small></b>
      <em>{{ store.conversations.length }} 个会话</em>
    </div>
    <div class="dash-kpi-item">
      <span>未读通知</span>
      <b>{{ store.unreadNotices }}<small>条</small></b>
      <em>教学任务相关</em>
    </div>
    <div class="dash-kpi-item">
      <span>待处理申请</span>
      <b>{{ store.pendingRequests }}<small>条</small></b>
      <em>{{ store.friends.length }} 位好友</em>
    </div>
  </div>

  <div class="dash-body">
    <div class="dash-main">
      <section class="card">
        <div class="card-heading">
          <h2>{{ tabs.find((t) => t.value === tab)?.label }}</h2>
          <div class="dash-toolbar msg-tabs">
            <button
              v-for="item in tabs"
              :key="item.value"
              class="btn secondary"
              :class="{ 'is-on': tab === item.value }"
              @click="switchTab(item.value)"
            >
              {{ item.label }}
            </button>
          </div>
        </div>

        <div v-if="tab === 'chats'" class="dash-list">
          <div v-if="!store.conversations.length" class="dash-empty">
            <h3>还没有会话</h3>
            <p>去通讯录里搜索同学，发出第一条好友申请。</p>
          </div>
          <button
            v-for="item in store.conversations"
            :key="item.id"
            class="dash-row chat-row"
            :class="{ active: item.id === activeId }"
            @click="openChat(item)"
          >
            <div class="dash-row-main">
              <div class="dash-row-title">
                {{ item.displayName }}
                <span v-if="item.unread" class="tag">{{ item.unread }} 条新消息</span>
              </div>
              <div class="dash-row-meta">{{ item.content.slice(0, 40) }} · {{ clock(item.createdAt) }}</div>
            </div>
          </button>
        </div>

        <div v-else-if="tab === 'friends'" class="dash-toolbar">
          <label class="field">
            <span>找同学</span>
            <input v-model="keyword" placeholder="完整邮箱或用户 ID" @keyup.enter="searchPeople" />
          </label>
          <label class="field">
            <span>验证消息（可选）</span>
            <input v-model="greeting" maxlength="200" placeholder="例如：一起备考计算机" />
          </label>
          <button class="btn" :disabled="searching" @click="searchPeople">
            {{ searching ? '查找中…' : '查找' }}
          </button>
        </div>

        <div v-else-if="tab === 'notices'" class="dash-toolbar">
          <button class="btn secondary" @click="readAll">全部标为已读</button>
          <button class="btn secondary" :disabled="!store.noticeHasMore" @click="store.loadNotices(false)">
            加载更多
          </button>
        </div>
      </section>

      <section v-if="tab === 'chats' && activeId" class="card">
        <div class="card-heading">
          <h2>{{ activeName }}</h2>
          <button class="btn secondary" @click="reloadChat">刷新消息</button>
        </div>
        <div class="chat-thread">
          <div
            v-for="item in sortedChats"
            :key="item.id"
            class="chat-bubble"
            :class="{ mine: item.senderId !== activeId }"
          >
            <p>{{ item.content }}</p>
            <time>{{ clock(item.createdAt) }}</time>
          </div>
          <p v-if="!sortedChats.length" class="muted small">还没有聊天记录，先说一句吧。</p>
        </div>
        <label class="field">
          <span>发消息</span>
          <textarea v-model="draft" rows="3" maxlength="2000" placeholder="一次最多 2000 字"></textarea>
        </label>
        <button class="btn" :disabled="!draft.trim()" @click="send">发送</button>
        <p v-if="history && !history.friend" class="dash-notice">
          对方已不在你的通讯录，历史消息仍会保留。
        </p>
      </section>

      <section v-if="tab === 'friends'" class="card">
        <div class="card-heading"><h2>通讯录</h2><span class="muted small">{{ store.friends.length }} 人</span></div>
        <div v-if="!store.friends.length" class="dash-empty">
          <h3>通讯录是空的</h3>
          <p>用上面的输入框搜索同学，对方接受后就会出现在这里。</p>
        </div>
        <div v-else class="dash-list">
          <div v-for="person in store.friends" :key="person.id" class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">{{ person.displayName }}</div>
              <div class="dash-row-meta">用户 {{ person.id.slice(0, 8) }}</div>
            </div>
            <button class="btn secondary dash-row-btn" @click="removeFriend(person)">删除</button>
          </div>
        </div>
        <div v-if="searchResults.length" class="dash-list search-list">
          <div v-for="person in searchResults" :key="person.id" class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">{{ person.displayName }}</div>
              <div class="dash-row-meta">{{ person.friend ? '已经是好友' : '还不是好友' }}</div>
            </div>
            <button v-if="!person.friend" class="btn secondary dash-row-btn" @click="apply(person)">
              加好友
            </button>
          </div>
        </div>
      </section>

      <section v-if="tab === 'requests'" class="card">
        <div class="card-heading">
          <h2>好友申请</h2><span class="muted small">{{ pendingCount }} 条待处理</span>
        </div>
        <div v-if="!store.requests.length" class="dash-empty">
          <h3>没有好友申请</h3>
          <p>收到或发出申请后都会显示在这里。</p>
        </div>
        <div v-else class="dash-list">
          <div v-for="item in store.requests" :key="item.id" class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">
                {{ item.displayName }}
                <span class="tag">{{ item.status === 'pending' ? '待处理' : item.status === 'accepted' ? '已接受' : '已拒绝' }}</span>
              </div>
              <div class="dash-row-meta">{{ item.greeting || '对方没有填写验证消息' }} · {{ clock(item.updatedAt) }}</div>
            </div>
            <template v-if="item.status === 'pending'">
              <button class="btn secondary dash-row-btn" @click="respond(item, true)">接受</button>
              <button class="btn secondary dash-row-btn" @click="respond(item, false)">拒绝</button>
            </template>
          </div>
        </div>
      </section>

      <section v-if="tab === 'notices'" class="card">
        <div class="card-heading"><h2>教学通知</h2><span class="muted small">{{ store.notices.length }} 条</span></div>
        <div v-if="!store.notices.length" class="dash-empty">
          <h3>还没有教学通知</h3>
          <p>老师布置任务、批改作业时会在这里提醒你。</p>
        </div>
        <div v-else class="dash-list">
          <div v-for="item in store.notices" :key="item.id" class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">
                {{ item.title }}<span v-if="!item.read" class="tag">未读</span>
              </div>
              <div class="dash-row-meta">{{ item.actorName }} · {{ clock(item.createdAt) }} · {{ item.kind }}</div>
              <p class="notice-text">{{ item.content }}</p>
            </div>
            <button v-if="!item.read" class="btn secondary dash-row-btn" @click="readNotice(item.id)">
              标为已读
            </button>
          </div>
        </div>
      </section>

      <p v-if="errorText" class="dash-error">{{ errorText }}</p>
    </div>

    <aside class="dash-rail">
      <section class="card rail-card">
        <div class="card-heading"><h2>消息规则</h2></div>
        <ul class="rail-notes">
          <li>只能和好友私聊，加好友需要用完整邮箱或用户 ID 搜索。</li>
          <li>删除好友不会删除历史消息。</li>
          <li>教学通知来自老师布置或批改任务的自动提醒。</li>
        </ul>
      </section>

      <section class="card rail-card">
        <div class="card-heading"><h2>同步状态</h2></div>
        <p class="muted small">
          {{ store.connected ? '实时通道已连接，新消息会立刻刷新未读数。' : '实时通道未连接，未读数每 20 秒同步一次。' }}
        </p>
        <button class="btn secondary block" @click="store.refreshAll()">刷新全部</button>
      </section>
    </aside>
  </div>
</template>

<style scoped>
.block {
  width: 100%;
  margin-top: 10px;
}
.dash-error {
  margin: 10px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.msg-tabs {
  gap: 6px;
}
.msg-tabs .btn.is-on {
  color: var(--c-accent-ink);
  background: var(--c-accent-soft);
  border-color: var(--c-accent-ring);
}
.chat-row {
  width: 100%;
  text-align: left;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  cursor: pointer;
}
.chat-row.active {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
}
.chat-thread {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 360px;
  margin-bottom: 12px;
  padding: 10px;
  overflow: auto;
  background: var(--c-surface-soft);
  border: 1px solid var(--c-line-soft);
  border-radius: 10px;
}
.chat-bubble {
  max-width: 78%;
  padding: 8px 10px;
  font-size: 12.5px;
  line-height: 1.7;
  color: #1f2937;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
}
.chat-bubble.mine {
  align-self: flex-end;
  color: var(--c-accent-ink);
  background: var(--c-accent-soft);
  border-color: var(--c-accent-border);
}
.chat-bubble p {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.chat-bubble time {
  display: block;
  margin-top: 4px;
  font-size: 10.5px;
  color: var(--c-muted);
  text-align: right;
}
.search-list {
  margin-top: 10px;
}
.notice-text {
  margin: 4px 0 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: #6b7280;
  white-space: pre-wrap;
}
</style>
