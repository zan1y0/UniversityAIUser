<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { request } from '../api/client';
import { useAppStore } from '../stores/app';

type UserRow = { id: string; email?: string; displayName: string; status: string; roles: string[]; deliveryStatus?: string;
  legacyLogin?: string; teacherLogin?: string; verified?: boolean; version?: number };
type Role = { code: string; name: string; permissions: string[]; version?: number };
type Permission = { code: string; name: string; category: string; description: string };
type Audit = { id: string; actorId?: string; actorName?: string; action: string; actionLabel?: string; target: string; targetLabel?: string;
  occurredAt: string | number; occurredAtText?: string; reason: string; traceId: string; before?: string; after?: string; beforeLabel?: string; afterLabel?: string };
type SystemLog = { time: string; level: string; levelLabel: string; thread: string; traceId: string; logger: string; message: string };
const app = useAppStore();
const has = (permission: string) => app.user?.permissions?.includes(permission) === true;
const roles = ['STUDENT', 'TEACHER', 'ADMIN'];
const users = ref<UserRow[]>([]);
const selected = ref<UserRow>();
const catalog = ref<Role[]>([]);
const permissions = ref<Permission[]>([]);
const logs = ref<Audit[]>([]);
const runtimeLogs = ref<SystemLog[]>([]);
const runtimePath = ref('');
const runtimeNotice = ref('');
const logSource = ref<'all' | 'error'>('all');
const logLevel = ref('ALL');
const logKeyword = ref('');
const logLimit = ref(100);
const panel = ref('users');
const reason = ref('');
const reasonInput = ref<HTMLInputElement | null>(null);
const detailCard = ref<HTMLElement | null>(null);
const search = ref('');
const roleFilter = ref('');
const name = ref('');
const email = ref('');
const candidate = ref('');
const setting = ref<{ announcement: string; version?: number }>({ announcement: '' });
const announcement = computed({
  get: () => setting.value.announcement,
  set: (value: string) => { setting.value = { ...setting.value, announcement: value }; },
});
const page = ref(0);
const error = ref('');
const notice = ref('');
const busy = ref(false);
const items = async <T,>(path: string): Promise<T[]> => (await request(path) as { items: T[] }).items;
const mutate = (path: string, method: string, body: object = {}) =>
  request(path, { method, body: { ...body, reason: reason.value.trim() } });
const userPath = (id: string) => '/admin/users/' + encodeURIComponent(id);
const invitationLabels: Record<string, string> = {
  PENDING: '邀请正在发送',
  SENT: '邮件服务已接收',
  FAILED: '邀请发送失败，可重发',
};
const accountStatusLabels: Record<string, string> = {
  PENDING_ACTIVATION: '待激活',
  ENABLED: '已启用',
  DISABLED: '已停用',
};
const roleLabels: Record<string, string> = {
  STUDENT: '学生',
  TEACHER: '老师',
  ADMIN: '管理员',
};
const statusText = (status?: string) => (status ? accountStatusLabels[status] ?? status : '—');
const rolesText = (list?: string[]) => (list ?? []).map((role) => roleLabels[role] ?? role).join('、') || '未分配角色';
const actionLabels: Record<string, string> = {
  ADMIN_BOOTSTRAPPED: '初始化管理员账号',
  ACCOUNT_ACTIVATED: '账号激活',
  TEACHER_CREATED: '发放老师账号',
  INVITATION_ISSUED: '发出账号邀请',
  INVITATION_DELIVERY: '发送邀请邮件',
  EMAIL_CHANGED: '修改绑定邮箱',
  INVITATION_CANCELLED: '取消账号邀请',
  USER_RENAMED: '修改用户姓名',
  USER_DISABLED: '停用账号',
  USER_ENABLED: '恢复账号',
  USER_ROLES_CHANGED: '调整用户角色',
  ROLE_RENAMED: '修改角色名称',
  ROLE_PERMISSIONS_CHANGED: '调整角色权限',
  SETTINGS_CHANGED: '修改平台配置',
};
const auditValueLabels: Record<string, string> = {
  PENDING_ACTIVATION: '待激活',
  ENABLED: '已启用',
  DISABLED: '已停用',
  PENDING: '待发送',
  SENT: '已发送',
  FAILED: '发送失败',
  CANCELLED: '已取消',
  STUDENT: '学生',
  TEACHER: '老师',
  ADMIN: '管理员',
};
const auditActionText = (entry: Audit) => entry.actionLabel || actionLabels[entry.action] || '其他管理操作';
const auditTimeText = (entry: Audit) => {
  if (entry.occurredAtText) return entry.occurredAtText;
  const time = Number(entry.occurredAt);
  return Number.isFinite(time) ? new Date(time).toLocaleString('zh-CN', { hour12: false }) : String(entry.occurredAt ?? '');
};
const auditActorText = (entry: Audit) => entry.actorName || (entry.actorId ? '未知用户' : '系统初始化');
const auditTargetText = (entry: Audit) => entry.targetLabel || (entry.target === 'platform.announcement' ? '平台公告' : '未知对象');
const auditValueText = (entry: Audit, side: 'before' | 'after') => {
  const provided = side === 'before' ? entry.beforeLabel : entry.afterLabel;
  if (provided) return provided;
  const raw = (side === 'before' ? entry.before : entry.after)?.trim();
  if (!raw) return '空';
  if (raw.startsWith('[') && raw.endsWith(']')) {
    const inner = raw.slice(1, -1).trim();
    if (!inner) return '无';
    return inner.split(',').map((item) => auditValueLabels[item.trim()] ?? item.trim()).join('、');
  }
  return auditValueLabels[raw] ?? raw;
};
async function loadSystemLogs() {
  const query = new URLSearchParams({ source: logSource.value, level: logLevel.value, keyword: logKeyword.value.trim(), limit: String(logLimit.value) });
  const data = await request('/admin/system-logs?' + query) as { items?: SystemLog[]; path?: string; message?: string };
  runtimeLogs.value = data.items ?? [];
  runtimePath.value = data.path || '';
  runtimeNotice.value = data.message || '';
}
const searchSystemLogs = () => { logLimit.value = 100; return run(loadSystemLogs); };
const resetSystemLogs = () => { logSource.value = 'all'; logLevel.value = 'ALL'; logKeyword.value = ''; logLimit.value = 100; return run(loadSystemLogs); };
const loadMoreLogs = () => { logLimit.value = Math.min(200, logLimit.value + 100); return run(loadSystemLogs); };
async function load() {
  if (panel.value === 'users' && has('user:list')) users.value = await items('/admin/users?' +
    new URLSearchParams({ email: search.value, role: roleFilter.value, page: String(page.value) }));
  if (panel.value === 'legacy') users.value = await items('/admin/users/legacy');
  if (panel.value === 'roles') {
    if (has('role:list')) catalog.value = await items('/admin/roles');
    if (has('permission:list')) permissions.value = await items('/admin/permissions');
  }
  if (panel.value === 'audit') logs.value = await items('/admin/audit?page=' + page.value);// 管理界面“操作日志”面板
  if (panel.value === 'system-logs') await loadSystemLogs();
  if (panel.value === 'settings') setting.value = (await request('/admin/settings') as { announcement: string; version?: number });
}
async function run(operation: () => Promise<unknown>, mutation = false, success = '操作已完成。') {
  if (busy.value) return;
  error.value = '';
  notice.value = '';
  if (mutation && !reason.value.trim()) {
    error.value = '请填写操作原因后再提交。';
    reasonInput.value?.focus();
    return;
  }
  busy.value = true;
  try {
    await operation();
    if (mutation) {
      notice.value = success;
      if (panel.value === 'settings') {
        setting.value = (await request('/admin/settings') as { announcement: string; version?: number });
      } else {
        await load();
        if (selected.value && (panel.value === 'users' || panel.value === 'legacy')) {
          try { selected.value = await request(userPath(selected.value.id)) as UserRow; } catch { /* 无详情权限时保留原对象 */ }
        }
      }
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败';
    if (mutation) {
      // 版本冲突等失败后刷新列表与详情，让用户基于最新 version 重试。
      try {
        if (panel.value === 'settings') setting.value = (await request('/admin/settings') as { announcement: string; version?: number });
        else {
          await load();
          if (selected.value && (panel.value === 'users' || panel.value === 'legacy')) {
            try { selected.value = await request(userPath(selected.value.id)) as UserRow; } catch { /* keep original error */ }
          }
        }
      } catch { /* keep original error */ }
    }
  } finally { busy.value = false; }
}
function sendTeacherInvitation() {
  return run(async () => {
    await mutate('/admin/teachers', 'POST', { email: email.value, displayName: name.value });
    email.value = '';
    name.value = '';
  }, true, '老师账号已创建，邮件服务已接收邀请。请老师查收邮件并激活账号。');
}
function selectPanel(value: string) {
  panel.value = value;
  page.value = 0;
  selected.value = undefined;
  void run(load);
}
async function detail(user: UserRow) {
  await run(async () => { selected.value = await request(userPath(user.id)) as UserRow; });
  if (selected.value?.id === user.id) await revealDetail();
}
async function revealDetail() {
  await nextTick();
  detailCard.value?.scrollIntoView({ behavior: 'smooth', block: 'center' });
}
async function openLegacy(user: UserRow) {
  selected.value = user;
  candidate.value = '';
  await revealDetail();
}
function findRole(role: string) {
  roleFilter.value = role;
  selectPanel('users');
}
onMounted(() => {
  const initial = has('user:list') || has('teacher:create') ? 'users' : has('user:update') ? 'legacy'
    : has('role:list') || has('permission:list') ? 'roles' : has('system:log:read') ? 'audit' : 'settings';
  if (initial !== 'settings' || has('system:config:manage')) selectPanel(initial);
});
</script>

<template>
  <section class="admin-workspace">
    <h1>平台管理</h1>
    <nav class="admin-actions" aria-label="管理模块">
      <button v-if="has('user:list') || has('teacher:create')" class="btn" type="button" @click="selectPanel('users')">用户与老师</button>
      <button v-if="has('user:update')" class="btn" type="button" @click="selectPanel('legacy')">历史账号</button>
      <button v-if="has('role:list') || has('permission:list')" class="btn" type="button" @click="selectPanel('roles')">角色与权限</button>
      <button v-if="has('system:log:read')" class="btn" type="button" @click="selectPanel('audit')">操作日志</button>
      <button v-if="has('system:log:read')" class="btn" type="button" @click="selectPanel('system-logs')">系统日志</button>
      <button v-if="has('system:config:manage')" class="btn" type="button" @click="selectPanel('settings')">系统配置</button>
    </nav>
    <label v-if="panel !== 'audit' && panel !== 'system-logs'">操作原因
      <input ref="reasonInput" v-model="reason" maxlength="250" placeholder="例如：新增考研指导老师" aria-required="true" />
    </label>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <template v-if="panel === 'users' || panel === 'legacy'">
      <form v-if="panel === 'users' && has('teacher:create')" class="identity-card" @submit.prevent="sendTeacherInvitation">
        <h2>发放老师账号</h2>
        <label>老师姓名<input v-model="name" required maxlength="32" /></label>
        <label>老师邮箱<input v-model="email" type="email" required /></label>
        <button class="btn primary" :disabled="busy">创建并发送邀请</button>
      </form>
      <form v-if="panel === 'users' && has('user:list')" class="admin-actions" @submit.prevent="page = 0; run(load)">
        <label>邮箱搜索 <input v-model="search" /></label>
        <label>角色 <select v-model="roleFilter"><option value="">全部</option><option v-for="role in roles" :key="role" :value="role">{{ roleLabels[role] || role }}</option></select></label>
        <button class="btn" :disabled="busy">查询</button>
      </form>
      <article v-if="selected" ref="detailCard" class="identity-card">
        <div class="admin-actions">
          <strong>用户详情</strong>
          <button class="text-btn small" type="button" @click="selected = undefined">关闭</button>
        </div>
        <h2>{{ selected.displayName || selected.legacyLogin || selected.id }}</h2>
        <p>用户 ID {{ selected.id }} · {{ selected.email || '待绑定邮箱' }} · {{ statusText(selected.status) }} · {{ panel === 'legacy' ? '历史账号' : rolesText(selected.roles) }}</p>
        <form v-if="panel === 'legacy'" @submit.prevent="run(() =>
          mutate(userPath(selected!.id) + '/legacy-binding', 'POST', { email: candidate, version: selected!.version }), true)">
          <label>待验证邮箱<input v-model="candidate" type="email" required /></label><button class="btn primary">发送认领邀请</button>
        </form>
        <template v-else>
          <form v-if="has('user:update')" @submit.prevent="run(() =>
            mutate(userPath(selected!.id), 'PATCH', { displayName: selected!.displayName, version: selected!.version }), true)">
            <label>姓名<input v-model="selected.displayName" required maxlength="32" /></label><button class="btn">保存姓名</button>
          </form>
          <form v-if="has('role:assign') && selected.verified" @submit.prevent="run(() =>
            mutate(userPath(selected!.id) + '/roles', 'PUT', { roles: selected!.roles, version: selected!.version }), true)">
            <fieldset><legend>用户角色</legend>
              <label v-for="role in roles" :key="role"><input v-model="selected.roles" type="checkbox" :value="role" /> {{ roleLabels[role] || role }}</label>
            </fieldset><button class="btn">保存角色</button>
          </form>
        </template>
      </article>
      <article v-for="user in users" :key="user.id" class="identity-card">
        <strong>{{ user.displayName || user.teacherLogin || user.legacyLogin || user.id }}</strong>
        <span>{{ user.email || '待绑定邮箱' }} · {{ statusText(user.status) }} · {{ panel === 'legacy' ? '历史账号' : rolesText(user.roles) }}</span>
        <span v-if="user.legacyLogin" class="muted small">原登录名：{{ user.legacyLogin }}</span>
        <span v-else-if="user.teacherLogin" class="muted small">原教师账号：{{ user.teacherLogin }}</span>
        <span v-if="user.deliveryStatus">{{ invitationLabels[user.deliveryStatus] ?? user.deliveryStatus }}</span>
        <span v-else-if="user.status === 'PENDING_ACTIVATION' && !user.email">{{
          panel === 'legacy' ? '尚未绑定邮箱，可在本页点击「发起邮箱认领」。' : '尚未绑定邮箱，可到「历史账号」发起认领。'
        }}</span>
        <div class="admin-actions">
          <button v-if="has('user:list')" class="btn" @click="detail(user)">详情</button>
          <button v-if="has('user:disable') && user.status === 'ENABLED'" class="btn" @click="run(() =>
            mutate(userPath(user.id) + '/disable', 'POST', { version: user.version }), true)">禁用</button>
          <button v-if="has('user:enable') && user.status === 'DISABLED' && user.verified" class="btn" @click="run(() =>
            mutate(userPath(user.id) + '/enable', 'POST', { version: user.version }), true)">恢复</button>
          <template v-if="user.deliveryStatus && user.status === 'PENDING_ACTIVATION'">
            <button v-if="has('teacher:invite') && has('user:update')" class="btn" @click="run(() =>
              mutate(userPath(user.id) + '/invitation/resend', 'POST', { version: user.version }), true, '邮件服务已接收重发的邀请，请使用最新邮件中的链接。')">重发邀请</button>
            <button v-if="has('teacher:manage') && has('user:update')" class="btn" @click="run(() =>
              mutate(userPath(user.id) + '/invitation/cancel', 'POST', { version: user.version }), true)">取消邀请</button>
          </template>
          <button v-if="panel === 'legacy'" class="btn" @click="openLegacy(user)">发起邮箱认领</button>
        </div>
      </article>
      <div v-if="panel === 'users' && has('user:list')" class="admin-actions">
        <button class="btn" :disabled="busy || page === 0" @click="page--; run(load)">上一页</button>
        <button class="btn" :disabled="busy || users.length < 50" @click="page++; run(load)">下一页</button>
      </div>
    </template>
    <template v-if="panel === 'roles'">
      <article v-for="role in catalog" :key="role.code" class="identity-card">
        <h2>{{ roleLabels[role.code] || role.name }}</h2>
        <label>角色名称<input v-model="role.name" :readonly="!has('role:update')" /></label>
        <div class="admin-actions">
          <button v-if="has('role:update')" class="btn" @click="run(() => mutate('/admin/roles/' + role.code, 'PATCH', { name: role.name, version: role.version }), true)">保存名称</button>
          <button v-if="has('user:list')" class="btn" @click="findRole(role.code)">查看角色成员</button>
        </div>
        <fieldset><legend>角色权限</legend>
          <label v-for="permission in permissions" :key="permission.code" :title="permission.description">
            <input v-model="role.permissions" type="checkbox" :value="permission.code" :disabled="!has('permission:assign')" />
            {{ permission.name }}
          </label>
        </fieldset>
        <button v-if="has('permission:assign') && permissions.length" class="btn primary" @click="run(() =>
          mutate('/admin/roles/' + role.code + '/permissions', 'PUT', { permissions: role.permissions, version: role.version }), true)">保存权限</button>
      </article>
      <details><summary>权限目录</summary><p v-for="permission in permissions" :key="permission.code">
        <b>{{ permission.name }}</b> · {{ permission.category }} · {{ permission.description }}
      </p></details>
    </template>
    <template v-if="panel === 'audit'">
      <article v-for="entry in logs" :key="entry.id" class="identity-card">
        <strong>{{ auditActionText(entry) }} · {{ auditTimeText(entry) }}</strong>
        <span>操作人 {{ auditActorText(entry) }} · 对象 {{ auditTargetText(entry) }} · 请求 {{ entry.traceId || '无' }}</span>
        <span>原因 {{ entry.reason || '未填写' }} · {{ auditValueText(entry, 'before') }} → {{ auditValueText(entry, 'after') }}</span>
      </article>
      <div class="admin-actions"><button class="btn" :disabled="busy || page === 0" @click="page--; run(load)">上一页</button>
        <button class="btn" :disabled="busy || logs.length < 50" @click="page++; run(load)">下一页</button></div>
    </template>
    <template v-if="panel === 'system-logs'">
      <form class="admin-actions" @submit.prevent="searchSystemLogs">
        <label>日志范围
          <select v-model="logSource"><option value="all">全部运行日志</option><option value="error">仅错误日志</option></select>
        </label>
        <label>日志级别
          <select v-model="logLevel"><option value="ALL">全部级别</option><option value="ERROR">错误</option>
            <option value="WARN">警告</option><option value="INFO">信息</option></select>
        </label>
        <label>关键字 <input v-model="logKeyword" maxlength="100" placeholder="输入请求编号、接口路径或错误关键字" /></label>
        <button class="btn primary" :disabled="busy">查询</button>
        <button class="btn" type="button" :disabled="busy" @click="resetSystemLogs">重置</button>
      </form>
      <p v-if="runtimePath" class="log-meta">日志文件：{{ runtimePath }} · 显示最近 {{ runtimeLogs.length }} 条（最新在前）</p>
      <p v-if="runtimeNotice" class="log-meta">{{ runtimeNotice }}</p>
      <p v-if="!runtimeLogs.length && !busy && !runtimeNotice" class="log-empty">没有符合条件的运行日志。</p>
      <article v-for="(entry, index) in runtimeLogs" :key="entry.time + '-' + index" class="identity-card">
        <strong><span class="log-level" :class="'log-' + entry.level.toLowerCase()">{{ entry.levelLabel }}</span>{{ entry.time }}</strong>
        <span>请求编号：{{ entry.traceId || '无' }}　线程：{{ entry.thread || '未知' }}</span>
        <pre class="log-message">{{ entry.message }}</pre>
      </article>
      <div v-if="runtimeLogs.length >= logLimit && logLimit < 200" class="admin-actions">
        <button class="btn" type="button" :disabled="busy" @click="loadMoreLogs">加载更多</button>
      </div>
    </template>
    <form v-if="panel === 'settings' && has('system:config:manage')" class="identity-card" @submit.prevent="run(() =>
      mutate('/admin/settings','PUT',{ announcement, version: setting.version }),true)">
      <label>平台公告<textarea v-model="announcement" maxlength="500" /></label><button class="btn primary">保存配置</button>
    </form>
  </section>
</template>

<style scoped>
.log-meta { color: #6b7280; font-size: 0.86rem; word-break: break-all; margin: 0.4rem 0; }
.log-empty { color: #6b7280; }
.log-level { display: inline-block; margin-right: 0.45rem; padding: 0.08rem 0.55rem; border: 1px solid currentColor; border-radius: 999px; font-size: 0.78rem; font-weight: 600; vertical-align: 1px; }
.log-error { color: #b42318; background: #fef3f2; }
.log-warn { color: #b54708; background: #fffaeb; }
.log-info, .log-debug, .log-trace { color: #175cd3; background: #eff8ff; }
.log-message { margin: 0; padding: 0.75rem; border: 1px solid var(--c-line); border-radius: 0.6rem; background: #f8faf7; font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 0.82rem; line-height: 1.55; white-space: pre-wrap; word-break: break-word; max-height: 18rem; overflow: auto; }
</style>
