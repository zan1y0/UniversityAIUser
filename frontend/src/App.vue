<!-- 文件说明：应用根组件。页面采用上下结构：顶栏（品牌 + 账户操作）在上，主内容自上而下排布。 -->
<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch, watchEffect, onUnmounted } from 'vue';
import { useMessagesStore } from './stores/messages';
import type { Component } from 'vue';
import { roleHome } from './domain/auth';
import { backend } from './api/backend';
const TeachingLiveView = defineAsyncComponent(() => import('./views/TeachingLiveView.vue'));
const liveViews: Record<string, Component> = {
  M01: defineAsyncComponent(() => import('./views/CompanionLiveView.vue')),
  M02: defineAsyncComponent(() => import('./views/SchoolsLiveView.vue')),
  M03: defineAsyncComponent(() => import('./views/PublicCoursesLiveView.vue')),
  M04: defineAsyncComponent(() => import('./views/ProfessionalCoursesLiveView.vue')),
  M05: defineAsyncComponent(() => import('./views/QaLiveView.vue')),
  M06: defineAsyncComponent(() => import('./views/PracticeLiveView.vue')),
  M06W: defineAsyncComponent(() => import('./views/WrongBookView.vue')),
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
import { useStudyStore } from './stores/study';
import AppIcon from './components/AppIcon.vue';
import HomeNav from './components/HomeNav.vue';
import HomeDeck from './views/HomeDeck.vue';
import type { DeckSection, HubGroup } from './views/home-views';
import NotificationBell from './components/NotificationBell.vue';
import FloatingCompanion from './components/FloatingCompanion.vue';
import StudyTimer from './components/StudyTimer.vue';
import TransferProgress from './components/TransferProgress.vue';
const app = useAppStore();
const messages = useMessagesStore();
watch(
  () => `${app.user?.id || ''}:${app.user?.activeRole || ''}`,
  () => {
    if (app.user && ['STUDENT', 'TEACHER'].includes(app.user.activeRole || '')) messages.start();
    else messages.stop();
  },
  { immediate: true },
);
onUnmounted(() => messages.stop());
const study = useStudyStore();
const route = useRoute();
const router = useRouter();
const roleLabels: Record<string, string> = { STUDENT: '学生', TEACHER: '老师', ADMIN: '管理员' };
const visibleModules = computed(() =>
  modules.filter((module) => {
    if (app.user?.activeRole === 'ADMIN') return false;
    if (app.user?.activeRole === 'TEACHER') return ['/teacher', '/messages'].includes(module.path);
    if (module.path === '/teacher' || module.path === '/companion') return false;
    return true;
  }),
);
const current = computed(() => modules.find((m) => m.path === route.path));
const liveView = computed(() => (current.value ? liveViews[current.value.module] : undefined));
/** 首页分屏：第一屏「我的学习」概览，第二屏「学习与提升」只放模块标签。 */
const dashboardComp = computed(() => liveViews['M10']);
const hubGroups = computed<HubGroup[]>(() =>
  ['学习', '提升', '教学']
    .map((label) => ({
      label,
      items: visibleModules.value
        .filter((m) => m.group === label)
        .map((m) => ({
          path: m.path,
          short: m.short,
          title: m.title,
          subtitle: m.subtitle,
          icon: m.icon,
        })),
    }))
    .filter((group) => group.items.length),
);
const homeSections = computed<DeckSection[]>(() => {
  if (!hubGroups.value.length) return [];
  return [
    {
      id: 'dashboard',
      path: '/dashboard',
      title: '学习工作台',
      subtitle: '看见每一步积累，让进步有迹可循。',
      short: '我的学习',
      icon: 'dashboard',
      group: '概览',
      comp: dashboardComp.value,
    },
    {
      id: 'hub',
      path: '/dashboard#hub',
      title: '学习与提升',
      subtitle: '选择一个模块，直接进入它的独立页面；模块内容不会堆在首页里。',
      short: '学习与提升',
      icon: 'layers',
      group: '学习与提升',
      hubGroups: hubGroups.value,
    },
  ];
});
/** 顶栏只有三个入口：我的学习（概览屏）/ 学习与提升（模块标签屏）/ 资讯与政策（独立页）。 */
const navItems = [
  { id: 'dashboard', label: '我的学习' },
  { id: 'hub', label: '学习与提升' },
  { id: 'news', label: '资讯与政策' },
];
/** 「学习与提升」下的九个模块页：都需要一个返回模块选择区的入口。 */
const isHubModule = computed(() =>
  Boolean(current.value && ['学习', '提升', '教学'].includes(current.value.group)),
);
/** 返回首页第二屏「学习与提升」，而不是首页第一屏，避免用户回来还要再滑一次。 */
function backToHub() {
  void router.push({ path: '/dashboard', hash: '#hub' });
}
const isHome = computed(() => route.path === '/dashboard' && homeSections.value.length > 0);
const deckRef = ref<InstanceType<typeof HomeDeck> | null>(null);
const deckActive = ref('dashboard');
watch(
  () => route.path,
  () => {
    if (route.path === '/dashboard') deckActive.value = route.hash.replace('#', '') || 'dashboard';
  },
  { immediate: true },
);
const activeSection = computed(() => {
  if (isHome.value) return deckActive.value === 'hub' ? 'hub' : 'dashboard';
  if (route.path === '/news') return 'news';
  if (current.value && ['学习', '提升', '教学'].includes(current.value.group)) return 'hub';
  return '';
});
/** 点导航：首页上直接滑到对应屏，别的页面则回首页定位；资讯与政策是独立页面。 */
function goSection(id: string) {
  if (id === 'news') {
    void router.push('/news');
    return;
  }
  if (isHome.value) {
    deckActive.value = id;
    deckRef.value?.scrollTo(id);
    history.replaceState(null, '', id === 'dashboard' ? location.pathname : `#${id}`);
    return;
  }
  if (id === 'dashboard') {
    void router.push('/dashboard');
    return;
  }
  void router.push({ path: '/dashboard', hash: `#${id}` });
}
// 消息页走整屏布局，管理端/教师端有自己的导航；其余学生页面都保留顶部导航。
const showNav = computed(
  () =>
    Boolean(route.path) &&
    !['/messages', '/admin', '/forbidden', '/login', '/activate'].includes(route.path) &&
    (!app.user || app.user.activeRole === 'STUDENT'),
);
// 首页开启整屏吸附滚动，离开首页立即关闭。
watchEffect(() => {
  document.documentElement.classList.toggle('deck-mode', isHome.value);
});
onUnmounted(() => document.documentElement.classList.remove('deck-mode'));
const isAdmin = computed(() => app.user?.activeRole === 'ADMIN');
async function switchWorkspace(workspace: string) {
  try {
    const user = await backend.switchWorkspace(workspace);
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
    // 主动退出：清空本账号持久化的待发队列与内存状态，重新登录后不会自动补发旧消息；
    // 刷新页面不经过这里，未确认的待发消息仍会恢复为可重试状态。
    messages.logout();
    app.clearSession();
    router.push('/login');
  } catch (error) {
    app.notify(error instanceof Error ? error.message : '退出未完成，请重试');
  }
}
</script>
<template>
  <a class="skip-link" href="#main-content">跳至主要内容</a>
  <div v-if="['/login', '/activate'].includes(route.path)"><RouterView /></div>
  <div v-else class="app-shell mode-live" :class="{ 'messages-shell': route.path === '/messages' }">
    <div class="workspace">
      <header class="topbar">
        <div class="topbar-row">
          <div class="topbar-left">
            <RouterLink :to="app.user ? roleHome(app.user) : '/dashboard'" class="brand">
              <span class="brand-mark"><AppIcon name="sparkles" :size="23" /></span>
              <span class="brand-text"
                ><span class="brand-name">研途 <b>AI</b></span
                ><small>你的考研成长伙伴</small></span
              ></RouterLink
            >
            <RouterLink v-if="isAdmin" to="/admin" class="module-tag is-solo">
              <span class="module-tag__icon"><AppIcon name="user" :size="15" /></span>
              <span class="module-tag__text">平台管理</span>
            </RouterLink>
          </div>
          <div class="topbar-actions">
            <RouterLink
              v-if="app.user && ['STUDENT', 'TEACHER'].includes(app.user.activeRole || '')"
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
            <NotificationBell
              v-if="app.user && app.user.activeRole === 'STUDENT'"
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
            <span class="profile-slot">
              <RouterLink to="/profile" class="profile-entry" title="个人主页">
                <span class="user-avatar">{{ app.displayName[0] }}</span
                ><span class="user-name">{{ app.displayName }}</span>
              </RouterLink>
            </span>
            <button v-if="app.user" class="icon-btn" aria-label="退出登录" @click="logout">
              <AppIcon name="logout" :size="17" />
            </button>
          </div>
        </div>
        <HomeNav v-if="showNav" :items="navItems" :active-id="activeSection" @select="goSection" />
      </header>
      <main id="main-content" tabindex="-1" :class="{ 'main--deck': isHome }">
        <template v-if="isHome">
          <h1 class="sr-only">学习工作台</h1>
          <div v-if="study.storageError" class="notice notice--deck">
            浏览器存储不可用，学习进度仅保留在当前页面会话。
          </div>
          <HomeDeck ref="deckRef" :sections="homeSections" @active="(id: string) => (deckActive = id)" />
          <footer class="page-footer page-footer--deck">
            <span>研途 AI · 把每一次努力，变成看得见的进步</span>
          </footer>
        </template>
        <div v-else class="page-view" :key="route.fullPath">
          <div v-if="current && route.path !== '/messages'" class="page-heading">
            <div>
              <button
                v-if="isHubModule && app.user?.activeRole === 'STUDENT'"
                type="button"
                class="hub-back"
                aria-label="返回学习与提升模块选择"
                @click="backToHub"
              >
                <span aria-hidden="true">←</span> 返回学习与提升
              </button>
              <h1>{{ current.title }}</h1>
              <p v-if="route.path !== '/dashboard'" class="muted">{{ current.subtitle }}</p>
            </div>
            <span class="date-label">{{
              new Date().toLocaleDateString('zh-CN', {
                month: 'long',
                day: 'numeric',
                weekday: 'long',
              })
            }}</span>
          </div>
          <div v-if="study.storageError" class="notice">
            浏览器存储不可用，学习进度仅保留在当前页面会话。
          </div>
          <component
            :is="liveView"
            v-if="liveView"
            :key="`live-${current?.module}-${route.path}`"
          />
          <RouterView v-else :key="route.fullPath" />
          <footer v-if="route.path !== '/messages'" class="page-footer">
            <span>研途 AI · 把每一次努力，变成看得见的进步</span>
          </footer>
        </div>
      </main>
    </div>
  </div>
  <FloatingCompanion
    v-if="!['/login', '/messages'].includes(route.path) && app.user?.activeRole === 'STUDENT'"
    :key="app.user?.id ?? ''"
    class="mode-live"
  />
  <StudyTimer
    v-if="app.user?.activeRole === 'STUDENT'"
    :key="`timer-${app.user?.id ?? ''}`"
  />
  <TransferProgress v-if="app.user" :key="`transfer-${app.user.activeRole ?? ''}`" />
  <div v-if="app.toast" class="toast" role="status">
    <AppIcon name="success" :size="18" />{{ app.toast }}
  </div>
</template>

<style scoped>
/* 移动布局仍需要提供退出入口。 */
.topbar-actions .icon-btn[aria-label='退出登录'] {
  display: inline-flex;
}
</style>
