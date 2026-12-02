<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, reactive, ref } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { Milestone, NewsFollows, Notice, Notification } from '../api/generated';

const categoryText: Record<string, string> = {
  policy: '政策',
  schoolNotice: '院校通知',
  registration: '报名',
  confirmation: '确认',
  admissionTicket: '准考证',
  exam: '考试',
};
const milestoneText: Record<string, string> = {
  registration: '报名',
  confirmation: '报名确认',
  admissionTicket: '准考证',
  exam: '初试',
};

const year = ref(new Date().getFullYear() + 1);
const programId = ref('');
const region = ref('');
const notices = ref<Notice[]>([]);
const milestones = ref<Milestone[]>([]);
const notifications = ref<Notification[]>([]);
const busy = ref(false);
const errorText = ref('');
const notice = ref('');

const unread = computed(() => notifications.value.filter((n) => !n.read).length);

const follows = ref<NewsFollows | null>(null);
const followForm = reactive({ programIds: '', region: '', year: new Date().getFullYear() + 1 });
const followBusy = ref(false);
const followError = ref('');
const followNotice = ref('');

async function loadFollows() {
  try {
    const value = await execute('op077', {});
    follows.value = value;
    followForm.programIds = value.programIds.join(', ');
    followForm.region = value.region ?? '';
    followForm.year = value.year;
  } catch (error) {
    followError.value = msg(error, '关注范围读取失败');
  }
}

async function saveFollows() {
  const current = follows.value;
  if (!current) {
    followError.value = '关注范围还没读取到，先刷新一次。';
    return;
  }
  followBusy.value = true;
  followError.value = '';
  followNotice.value = '';
  try {
    const ids = followForm.programIds
      .split(/[\s,，;；]+/)
      .map((id) => id.trim())
      .filter(Boolean);
    const updated = await execute('op078', {
      body: {
        programIds: [...new Set(ids)],
        region: followForm.region.trim() || null,
        year: Number(followForm.year),
        version: current.version,
      },
    });
    follows.value = updated;
    followForm.programIds = updated.programIds.join(', ');
    followNotice.value = `已保存 · 关注 ${updated.programIds.length} 个专业 / ${updated.region || '全国'}`;
  } catch (error) {
    followError.value = msg(error, '关注范围保存失败，请检查专业 ID 格式');
  } finally {
    followBusy.value = false;
  }
}

const compareId = ref('');
const compareTitle = ref('');
const fromVersion = ref(1);
const toVersion = ref(1);
const comparing = ref(false);
const changes = ref<{ field: string; before: string | null; after: string | null }[] | null>(null);

const changeFields: Record<string, string> = {
  title: '标题',
  content: '正文',
  publishedAt: '发布时间',
  sources: '来源',
};

function openCompare(item: Notice) {
  compareId.value = item.id;
  compareTitle.value = item.title;
  fromVersion.value = Math.max(1, item.version - 1);
  toVersion.value = item.version;
  changes.value = null;
  errorText.value = '';
}

async function compare() {
  if (!compareId.value) return;
  comparing.value = true;
  errorText.value = '';
  try {
    const result = await execute('op076', {
      path: { id: compareId.value },
      query: { fromVersion: Number(fromVersion.value), toVersion: Number(toVersion.value) },
    });
    changes.value = result.changes;
    if (!result.changes.length) notice.value = '两个版本之间没有字段变化';
  } catch (error) {
    changes.value = null;
    errorText.value = msg(error, '版本对比失败，请确认版本号存在');
  } finally {
    comparing.value = false;
  }
}

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}
function day(value: string | null): string {
  return value ? value.slice(0, 10) : '待公布';
}

async function load() {
  busy.value = true;
  errorText.value = '';
  try {
    const page = await execute('op075', {
      query: {
        year: Number(year.value),
        page: 1,
        pageSize: 20,
        ...(programId.value.trim() ? { programId: programId.value.trim() } : {}),
        ...(region.value.trim() ? { region: region.value.trim() } : {}),
      },
    });
    notices.value = page.items;
    const marks = await execute('op079', {
      query: {
        year: Number(year.value),
        ...(programId.value.trim() ? { programId: programId.value.trim() } : {}),
        ...(region.value.trim() ? { region: region.value.trim() } : {}),
      },
    });
    milestones.value = marks.items;
    const feed = await execute('op080', { query: { unreadOnly: false, page: 1, pageSize: 10 } });
    notifications.value = feed.items;
  } catch (error) {
    errorText.value = msg(error, '资讯读取失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function markRead(item: Notification) {
  if (item.read) return;
  notice.value = '正在标记已读…';
  try {
    await execute('op081', { path: { id: item.id }, body: { version: item.version } });
    notifications.value = notifications.value.map((n) =>
      n.id === item.id ? { ...n, read: true } : n,
    );
    notice.value = '';
  } catch (error) {
    errorText.value = msg(error, '标记已读失败');
    notice.value = '';
  }
}

onMounted(() => {
  void load();
  void loadFollows();
});
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>资讯与政策<span class="strip-sep">·</span>{{ year }} 考研
      <span class="strip-sep">·</span>{{ region || '全国' }}
    </div>
    <div class="strip-right">{{ notice || `${notices.length} 条资讯 · ${unread} 条未读` }}</div>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>政策与通知</span>
      <b>{{ notices.length }}<small>条</small></b>
      <em>{{ year }} 年</em>
    </div>
    <div class="dash-kpi-item">
      <span>关键节点</span>
      <b>{{ milestones.length }}<small>个</small></b>
      <em>报名 / 确认 / 准考证 / 初试</em>
    </div>
    <div class="dash-kpi-item">
      <span>未读提醒</span>
      <b>{{ unread }}<small>条</small></b>
      <em>共 {{ notifications.length }} 条</em>
    </div>
  </div>

  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '资讯与政策' },
      { id: 'secondary', label: '提醒与订阅' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>筛选范围</h2>
            <span class="muted small">{{ notice }}</span>
          </div>
          <div class="dash-toolbar">
            <label class="field field-narrow">
              <span>年份</span>
              <input v-model.number="year" type="number" min="2000" max="2100" />
            </label>
            <label class="field">
              <span>院校专业 ID</span>
              <input v-model="programId" placeholder="可选，来自择校" />
            </label>
            <label class="field field-narrow">
              <span>地区</span>
              <input v-model="region" placeholder="如 北京" />
            </label>
            <button class="btn" :disabled="busy" @click="load">刷新资讯</button>
          </div>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>政策与院校通知</h2>
            <span class="muted small">{{ notices.length }} 条</span>
          </div>
          <div v-if="!notices.length" class="dash-empty">
            <h3>还没有资讯</h3>
            <p>换一个年份或地区再试；来源由服务端按关注范围推送。</p>
          </div>
          <div v-else class="dash-list">
            <div v-for="item in notices" :key="item.id" class="dash-row">
              <div class="dash-row-main">
                <div class="dash-row-title">
                  {{ item.title }}
                  <span class="tag">{{ categoryText[item.category] || item.category }}</span>
                </div>
                <div class="dash-row-meta">
                  {{ day(item.publishedAt) }} · {{ item.sources[0]?.title || '来源待补充' }}
                </div>
                <p class="notice-body">{{ item.content.slice(0, 90) }}</p>
              </div>
              <button class="btn secondary dash-row-btn" @click="openCompare(item)">
                版本记录
              </button>
            </div>
          </div>
        </section>
        <section v-if="compareId" class="card">
          <div class="card-heading">
            <h2>版本对比</h2>
            <button class="btn secondary" @click="compareId = ''">关闭</button>
          </div>
          <p class="muted small compare-title">{{ compareTitle }}</p>
          <div class="dash-toolbar">
            <label class="field field-narrow">
              <span>起始版本</span>
              <input v-model.number="fromVersion" type="number" min="1" />
            </label>
            <label class="field field-narrow">
              <span>目标版本</span>
              <input v-model.number="toVersion" type="number" min="1" />
            </label>
            <button class="btn" :disabled="comparing" @click="compare">
              {{ comparing ? '对比中…' : '开始对比' }}
            </button>
          </div>
          <div v-if="changes && changes.length" class="dash-list">
            <div v-for="change in changes" :key="change.field" class="dash-row">
              <div class="dash-row-main">
                <div class="dash-row-title">{{ changeFields[change.field] || change.field }}</div>
                <div class="dash-row-meta">
                  <span class="muted">改前：</span>{{ (change.before || '空').slice(0, 160) }}
                </div>
                <div class="dash-row-meta">
                  <span class="muted">改后：</span>{{ (change.after || '空').slice(0, 160) }}
                </div>
              </div>
            </div>
          </div>
          <p v-else-if="changes" class="dash-notice">两个版本内容一致，没有可显示的字段差异。</p>
        </section>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading">
            <h2>关注范围</h2>
            <span class="muted small">决定推送哪些政策</span>
          </div>
          <label class="field">
            <span>院校专业 ID</span>
            <textarea
              v-model="followForm.programIds"
              rows="2"
              placeholder="逗号分隔的专业 UUID，可留空"
            ></textarea>
          </label>
          <label class="field">
            <span>地区</span>
            <input v-model="followForm.region" placeholder="留空表示全国" />
          </label>
          <label class="field">
            <span>年份</span>
            <input v-model.number="followForm.year" type="number" min="2000" max="2100" />
          </label>
          <button
            class="btn secondary block"
            :disabled="followBusy || !follows"
            @click="saveFollows"
          >
            {{ followBusy ? '保存中…' : '保存关注范围' }}
          </button>
          <p v-if="followNotice" class="muted small">{{ followNotice }}</p>
          <p v-if="followError" class="dash-error">{{ followError }}</p>
        </section>
        <section class="card rail-card">
          <div class="card-heading"><h2>关键节点</h2></div>
          <p v-if="!milestones.length" class="muted small">暂无节点，换年份试试。</p>
          <ul v-else class="rail-notes">
            <li v-for="m in milestones" :key="m.id">
              <b>{{ milestoneText[m.type] || m.type }}</b>
              <span class="muted"
                >{{ day(m.startsAt) }} → {{ day(m.endsAt)
                }}{{ m.verified ? '' : '（待核对）' }}</span
              >
            </li>
          </ul>
        </section>
        <section class="card rail-card">
          <div class="card-heading">
            <h2>提醒</h2>
            <span class="muted small">{{ unread }} 条未读</span>
          </div>
          <p v-if="!notifications.length" class="muted small">还没有提醒。</p>
          <ul v-else class="rail-notes">
            <li v-for="n in notifications.slice(0, 5)" :key="n.id" :class="{ unread: !n.read }">
              <b>{{ n.title }}</b>
              <span class="muted">{{ n.content.slice(0, 40) }}</span>
              <button v-if="!n.read" class="link-btn" @click="markRead(n)">标为已读</button>
            </li>
          </ul>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.field-narrow {
  flex: 0 0 110px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.notice-body {
  margin: 4px 0 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: #6b7280;
}
.compare-title {
  margin: 0 0 8px;
}
.rail-notes li.unread b {
  color: var(--c-accent-dark);
}
.link-btn {
  margin-top: 4px;
  padding: 0;
  font-size: 11px;
  color: var(--c-accent);
  background: none;
  border: 0;
  cursor: pointer;
}
</style>
