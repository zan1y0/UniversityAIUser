/**
 * 文件说明：Vue Router 配置，定义页面路由并按登录状态、演示模式和当前角色执行导航守卫。
 */
import { ApiError } from '../api/client';
import { createRouter, createWebHistory } from 'vue-router';
import { useAppStore } from '../stores/app';
import { backend } from '../api/backend';
import { roleHome, allowedRolePath } from '../domain/auth';
export const modules = [
  {
    path: '/dashboard',
    title: '学习工作台',
    short: '学习数据',
    module: 'M10',
    icon: 'dashboard',
    group: '概览',
    subtitle: '看见每一步积累，让进步有迹可循。',
  },
  {
    path: '/companion',
    title: '数字人陪伴督学',
    short: '陪伴督学',
    module: 'M01',
    icon: 'companion',
    group: '学习',
    subtitle: '有人陪你坚持，也有人提醒你适时休息。',
  },
  {
    path: '/schools',
    title: '智能择校与专业分析',
    short: '智能择校',
    module: 'M02',
    icon: 'school',
    group: '学习',
    subtitle: '从自身基础出发，找到适合你的备考目标。',
  },
  {
    path: '/public-courses',
    title: '公共课智能辅导',
    short: '公共课学习',
    module: 'M03',
    icon: 'book',
    group: '学习',
    subtitle: '政治、英语、数学，把知识学成自己的。',
  },
  {
    path: '/professional-courses',
    title: '专业课学习支持',
    short: '专业课学习',
    module: 'M04',
    icon: 'layers',
    group: '学习',
    subtitle: '沿着知识体系，掌握重点与解题思路。',
  },
  {
    path: '/qa',
    title: 'AI 答疑与解题',
    short: 'AI 答疑',
    module: 'M05',
    icon: 'chat',
    group: '学习',
    subtitle: '不止知道答案，更要理解每一步为什么。',
  },
  {
    path: '/practice',
    title: '刷题与错题专项训练',
    short: '刷题与错题',
    module: 'M06',
    icon: 'pen',
    group: '提升',
    subtitle: '每一道错题，都能成为下一次的进步。',
  },
  {
    path: '/planning',
    title: '个性化学习规划',
    short: '学习计划',
    module: 'M07',
    icon: 'calendar',
    group: '提升',
    subtitle: '把大目标拆成今天能完成的小任务。',
  },
  {
    path: '/exams',
    title: '模考与估分系统',
    short: '模考与估分',
    module: 'M08',
    icon: 'exam',
    group: '提升',
    subtitle: '在限时练习中找到节奏，查漏补缺。',
  },
  {
    path: '/interview',
    title: '复试 AI 训练',
    short: '复试训练',
    module: 'M09',
    icon: 'mic',
    group: '提升',
    subtitle: '练习表达与思考，从容走进下一段旅程。',
  },
  {
    path: '/news',
    title: '资讯与政策提醒',
    short: '资讯与政策',
    module: 'M11',
    icon: 'bell',
    group: '资讯',
    subtitle: '及时核对关键事项，让备考有条不紊。',
  },
  { path: '/teacher', title: '教学工作台', short: '教学工作台', module: 'T01', icon: 'book', group: '教学', subtitle: '查看授权学习概况，陪伴学生完成每一步。' },
  { path: '/teaching', title: '老师与任务', short: '老师与任务', module: 'T02', icon: 'calendar', group: '教学', subtitle: '选择指导老师，查看并完成教学任务。' },
];
const router = createRouter({
  history: createWebHistory(),
  /**
   * 每次路由切换后将页面滚动到顶部。
   */
  scrollBehavior: () => ({ top: 0 }),
  routes: [
    { path: '/', redirect: '/login' },
    { path: '/login',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/LoginView.vue'), meta: { title: '登录' } },
    { path: '/activate',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/ActivationView.vue'), meta: { public: true, title: '激活账号' } },
    { path: '/account',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/AccountView.vue'), meta: { title: '账号设置' } },
    { path: '/admin',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/AdminView.vue'), meta: { title: '平台管理' } },
    { path: '/forbidden',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/ForbiddenView.vue'), meta: { title: '无访问权限' } },
    { path: '/teacher',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/TeachingView.vue') },
    { path: '/teaching',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/TeachingView.vue') },
    { path: '/dashboard',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/DashboardView.vue') },
    { path: '/companion',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/CompanionView.vue') },
    { path: '/schools',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/SchoolsView.vue') },
    {
      path: '/schools/console',
      /**
       * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
       */
      component: () => import('../components/ContractWorkspace.vue'),
      meta: { title: '择校接口联调', module: 'M02' },
    },    { path: '/public-courses',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/PublicCoursesView.vue') },
    {
      path: '/professional-courses',
      /**
       * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
       */
      component: () => import('../views/ProfessionalCoursesView.vue'),
    },
    { path: '/qa',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/QaView.vue') },
    { path: '/practice',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/PracticeView.vue') },
    { path: '/planning',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/PlanningView.vue') },
    { path: '/exams',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/ExamsView.vue') },
    { path: '/interview',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/InterviewView.vue') },
    { path: '/news',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/NewsView.vue') },
    { path: '/:pathMatch(.*)*',
    /**
     * 按需导入当前路由对应的 Vue 页面组件，减少首屏加载量。
     */
    component: () => import('../views/NotFoundView.vue') },
  ],
});
router.beforeEach(async (to) => {
  const app = useAppStore();
  if (to.meta.public) return;
  if (app.mode === 'live' && !app.user && !app.sessionChecked && to.path !== '/login') {
    app.sessionChecked = true;
    try {
      app.user = await backend.currentUser();
    } catch {
      /* 401或服务不可用时明确进入登录页。 */
    }
  }
  if (app.mode === 'live' && !app.user && to.path !== '/login')
    return { path: '/login', query: { redirect: to.fullPath } };
  if (app.mode === 'live' && app.user && !allowedRolePath(app.user, to.path)) return to.path === '/admin' ? '/forbidden' : roleHome(app.user);
  if (app.mode === 'demo' && ['/teacher', '/teaching', '/admin', '/account'].includes(to.path)) return '/login';
});
router.afterEach((to) => {
  document.title = `${modules.find((m) => m.path === to.path)?.title || to.meta.title || '页面'} · 研途 AI`;
});
window.addEventListener('auth-expired', () => {
  const app = useAppStore();
  if (!app.user) return;
  app.setMode('live');
  app.sessionChecked = true;
  app.notify('登录已过期，请重新登录');
  if (router.currentRoute.value.path !== '/login')
    void router.replace({
      path: '/login',
      query: { redirect: router.currentRoute.value.fullPath },
    });
});
export default router;

let refreshingPermissions = false;
window.addEventListener('permissions-changed', async () => {
  const app = useAppStore();
  if (!app.user || refreshingPermissions) return;
  refreshingPermissions = true;
  try {
    app.user = await backend.currentUser();
  } catch (error) {
    if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
      app.setMode('live');
      await router.replace('/login');
    }
  } finally {
    refreshingPermissions = false;
  }
});
