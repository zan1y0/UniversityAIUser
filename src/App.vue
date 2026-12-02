<script setup lang="ts">
import { computed, ref, defineAsyncComponent, watch, onUnmounted } from 'vue';
import { useMessagesStore } from './stores/messages';
import type { Component } from 'vue';
import { roleHome } from './domain/auth';
import { backend } from './api/backend';
const ContractWorkspace = defineAsyncComponent(() => import('./components/ContractWorkspace.vue'));
const TeachingLiveView = defineAsyncComponent(() => import('./views/TeachingLiveView.vue'));
const liveViews: Record<string, Component> = {
  M01: defineAsyncComponent(() => import('./views/CompanionLiveView.vue')),
  M02: defineAsyncComponent(() => import('./views/SchoolsLiveView.vue')),
  M03: defineAsyncComponent(() => import('./views/PublicCoursesLiveView.vue')),
  M04: defineAsyncComponent(() => import('./views/ProfessionalCoursesLiveView.vue')),
  M05: defineAsyncComponent(() => import('./views/QaLiveView.vue')),
  M06: defineAsyncComponent(() => import('./views/PracticeLiveView.vue')),
  M07: defineAsyncComponent(() => import('./views/PlanningLiveView.vue')),
  M08: defineAsyncComponent(() => import('./views/ExamsLiveView.vue')),
  M09: defineAsyncComponent(() => import('./views/InterviewLiveView.vue')),
  M10: defineAsyncComponent(() => import('./views/DashboardLiveView.vue')),
  M11: defineAsyncComponent(() => import('./views/NewsLiveView.vue')),
  T01: TeachingLiveView,
  T02: TeachingLiveView,
};
import { useRoute, useRouter } from 'vue-router';
import { modules } from './router';
import { useAppStore } from './stores/app';
import StudyTimer from './components/StudyTimer.vue';
import { useCatalogStore } from './stores/catalog';
import { useStudyStore } from './stores/study';
import AppIcon from './components/AppIcon.vue';
import NotificationBell from './components/NotificationBell.vue';
import FloatingCompanion from './components/FloatingCompanion.vue';
const app = useAppStore();
const messages = useMessagesStore();
const catalog = useCatalogStore();
watch(
  () => (app.mode === 'live' ? app.user?.id : undefined),
  (id) => {
    if (id) void catalog.loadProfile();
  },
  { immediate: true },
);
watch(
  () => `${app.mode}:${app.user?.id || ''}:${app.user?.activeRole || ''}`,
  () => {
    if (
      app.mode === 'live' &&
      app.user &&
      ['STUDENT', 'TEACHER'].includes(app.user.activeRole || '')
    )
      messages.start();
    else messages.stop();
  },
  { immediate: true },
);
onUnmounted(() => messages.stop());
const study = useStudyStore();
const route = useRoute();
const router = useRouter();
const menuOpen = ref(false);
const roleLabels: Record<string, string> = { STUDENT: '学生', TEACHER: '老师', ADMIN: '管理员' };
const visibleModules = computed(() =>
  modules.filter((module) => {
    if (app.user?.activeRole === 'ADMIN') return false;
    if (app.user?.activeRole === 'TEACHER') return ['/teacher', '/messages'].includes(module.path);
    if (module.path === '/messages') return app.mode === 'live';
    if (module.path === '/teacher' || module.path === '/companion') return false;
    return app.mode === 'live' || module.path !== '/teaching';
  }),
);
const current = computed(() => modules.find((m) => m.path === route.path));
const liveView = computed(() =>
  app.mode === 'live' && current.value ? liveViews[current.value.module] : undefined,
);
function switchMode() {
  app.setMode(app.mode === 'demo' ? 'live' : 'demo');
  router.push(app.mode === 'live' ? '/login' : '/dashboard');
}
async function switchWorkspace(workspace: string) {
  try {
    const user = await backend.switchWorkspace(workspace);
    app.setMode('live');
    app.user = user;
    app.sessionChecked = true;
    await router.replace(roleHome(user));
  } catch (error) {
    app.notify(error instanceof Error ? error.message : '切换失败');
  }
}
async function logout() {
  try {
    await backend.logout();
    app.setMode('live');
    router.push('/login');
  } catch (error) {
    app.notify(error instanceof Error ? error.message : '退出未完成，请重试');
  }
}
function resetDemo() {
  if (window.confirm('清空所有本地演示进度、计划和模考记录？')) {
    study.reset();
    app.notify('演示数据已清空');
  }
}
</script>
<template>
  <a class="skip-link" href="#main-content">跳至主要内容</a>
  <div v-if="['/login', '/activate'].includes(route.path)"><RouterView /></div>
  <div
    v-else
    class="app-shell"
    :class="[`mode-${app.mode}`, { 'messages-shell': route.path === '/messages' }]"
  >
    <button
      v-if="menuOpen"
      class="sidebar-backdrop"
      aria-label="关闭导航"
      @click="menuOpen = false"
    ></button>
    <aside class="sidebar" :class="{ open: menuOpen }">
      <RouterLink
        :to="app.user ? roleHome(app.user) : '/dashboard'"
        class="brand"
        @click="menuOpen = false"
        ><span class="brand-mark"><AppIcon name="sparkles" :size="25" /></span
        ><span>研途 <b>AI</b><small>你的考研成长伙伴</small></span></RouterLink
      >
      <nav aria-label="模块导航">
        <RouterLink
          v-if="app.user?.activeRole === 'ADMIN'"
          to="/admin"
          class="nav-item"
          @click="menuOpen = false"
        >
          <AppIcon name="user" :size="19" /><span>平台管理</span>
        </RouterLink>
        <template
          v-for="group in ['概览', '学习', '提升', '资讯', '教学'].filter((g) =>
            visibleModules.some((m) => m.group === g),
          )"
          :key="group"
          ><p class="nav-label">{{ group }}</p>
          <RouterLink
            v-for="m in visibleModules.filter((v) => v.group === group)"
            :key="m.path"
            :to="m.path"
            class="nav-item"
            @click="menuOpen = false"
            ><AppIcon :name="m.icon" :size="19" /><span>{{ m.short }}</span></RouterLink
          ></template
        >
      </nav>
      <div class="sidebar-bottom">
        <span class="status-dot"></span><span>一步一个脚印，向目标靠近。</span>
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div class="breadcrumb">
          <button class="icon-btn mobile-menu" aria-label="打开导航" @click="menuOpen = !menuOpen">
            <AppIcon name="menu" /></button
          ><span>我的学习空间</span><AppIcon name="chevron" :size="14" /><strong>{{
            current?.short || route.meta.title || '页面'
          }}</strong>
        </div>
        <div class="topbar-actions">
          <RouterLink
            v-if="
              app.mode === 'live' &&
              app.user &&
              ['STUDENT', 'TEACHER'].includes(app.user.activeRole || '')
            "
            to="/messages"
            class="message-entry"
            aria-label="打开我的消息"
          >
            <AppIcon name="chat" :size="19" />
            <span
              v-if="messages.unreadChats + messages.unreadNotices + messages.pendingRequests"
              class="message-count"
              >{{
                Math.min(
                  99,
                  messages.unreadChats + messages.unreadNotices + messages.pendingRequests,
                )
              }}</span
            >
          </RouterLink>
          <button class="mode-toggle" @click="switchMode">
            <span class="status-dot" :class="{ live: app.mode === 'live' }"></span
            >{{ app.mode === 'demo' ? '演示模式' : '真实接口模式' }}<span class="small">切换</span>
          </button>
          <NotificationBell
            v-if="app.mode === 'live' && app.user && app.user.activeRole === 'STUDENT'"
            :key="app.user.id"
          />
          <RouterLink v-if="app.user" to="/account">账号设置</RouterLink>
          <select
            v-if="app.user?.roles && app.user.roles.length > 1"
            aria-label="切换工作空间"
            :value="app.user.activeRole"
            @change="switchWorkspace(($event.target as HTMLSelectElement).value)"
          >
            <option v-for="role in app.user.roles" :key="role" :value="role">
              {{ roleLabels[role] || role }}
            </option>
          </select>
          <span class="user-avatar">{{ app.displayName[0] }}</span
          ><span class="user-name">{{ app.displayName }}</span
          ><button v-if="app.user" class="icon-btn" aria-label="退出登录" @click="logout">
            <AppIcon name="logout" :size="17" />
          </button>
        </div>
      </header>
      <main id="main-content" tabindex="-1">
        <div v-if="!route.meta.title && route.path !== '/messages'" class="page-heading">
          <div>
            <h1>{{ current?.title || '页面未找到' }}</h1>
            <p class="muted">{{ current?.subtitle }}</p>
          </div>
          <span class="date-label">{{
            new Date().toLocaleDateString('zh-CN', {
              month: 'long',
              day: 'numeric',
              weekday: 'long',
            })
          }}</span>
        </div>
        <details v-if="app.mode === 'demo'" class="demo-banner demo-disclosure">
          <summary>当前为前端演示。<span>查看数据说明</span></summary>
          <p>示例院校、学习资料与 AI 回复均不代表真实业务结果；本地学习操作仅保存在本浏览器。</p>
        </details>
        <div v-if="study.storageError" class="notice">
          浏览器存储不可用，演示进度仅保留在当前页面会话。
        </div>
        <component
          :is="liveView"
          v-if="liveView"
          :key="`live-${current?.module}-${route.path}`"
        /><ContractWorkspace
          v-else-if="app.mode === 'live' && current?.module.startsWith('M')"
          :key="route.path"
        /><RouterView v-else :key="`${app.mode}-${route.path}`" />
        <footer v-if="route.path !== '/messages'" class="page-footer">
          <span>研途 AI · 把每一次努力，变成看得见的进步</span
          ><button v-if="app.mode === 'demo'" class="text-btn small" @click="resetDemo">
            清空演示数据
          </button>
        </footer>
      </main>
    </div>
  </div>
  <FloatingCompanion
    v-if="
      !['/login', '/messages'].includes(route.path) &&
      (app.mode === 'demo' || app.user?.activeRole === 'STUDENT')
    "
    :key="`${app.mode}-${app.user?.id ?? ''}`"
    :class="`mode-${app.mode}`"
  />
  <div v-if="app.toast" class="toast" role="status">
    <AppIcon name="success" :size="18" />{{ app.toast }}
  </div>
  <StudyTimer
    v-if="app.mode === 'live' && app.user?.activeRole === 'STUDENT' && route.path !== '/login'"
    :key="`timer-${app.user.id}`"
  />
</template>

<style scoped>
/* 移动布局仍需要提供退出入口。 */
.topbar-actions .icon-btn[aria-label='退出登录'] {
  display: inline-flex;
}
</style>
