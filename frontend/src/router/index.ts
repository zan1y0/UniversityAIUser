import { ApiError } from '../api/client';
import { createRouter, createWebHistory } from 'vue-router';
import { useAppStore } from '../stores/app';
import { backend } from '../api/backend';
import { roleHome, allowedRolePath } from '../domain/auth';
export const modules = [
  {
    path: '/messages',
    title: '我的消息',
    short: '我的消息',
    module: 'C01',
    icon: 'chat',
    group: '资讯',
    subtitle: '与好友交流，查看好友申请和教学通知。',
  },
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
    path: '/wrong-book',
    title: '错题本复习',
    short: '错题本',
    module: 'M06W',
    icon: 'pen',
    group: '提升',
    subtitle: '把错过的题，一道一道补回来。',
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
  {
    path: '/teacher',
    title: '教学工作台',
    short: '教学工作台',
    module: 'T01',
    icon: 'book',
    group: '教学',
    subtitle: '查看授权学习概况，陪伴学生完成每一步。',
  },
  {
    path: '/teaching',
    title: '老师与任务',
    short: '老师与任务',
    module: 'T02',
    icon: 'calendar',
    group: '教学',
    subtitle: '选择指导老师，查看并完成教学任务。',
  },
];
const router = createRouter({
  history: createWebHistory(),
  // 带 hash 的跳转（首页分屏 #hub / #dashboard）交给 HomeDeck 自己定位，避免先滚到顶部再被覆盖。
  scrollBehavior: (to) => (to.hash ? false : { top: 0 }),
  routes: [
    { path: '/', redirect: '/dashboard' },
    { path: '/messages', component: () => import('../views/MessagesView.vue') },
    { path: '/login', component: () => import('../views/LoginView.vue'), meta: { title: '登录' } },
    {
      path: '/activate',
      component: () => import('../views/ActivationView.vue'),
      meta: { public: true, title: '激活账号' },
    },
    {
      path: '/profile',
      component: () => import('../views/ProfileView.vue'),
      meta: { title: '个人主页' },
    },
    {
      path: '/account',
      component: () => import('../views/AccountView.vue'),
      meta: { title: '账号设置' },
    },
    {
      path: '/admin',
      component: () => import('../views/AdminView.vue'),
      meta: { title: '平台管理' },
    },
    {
      path: '/forbidden',
      component: () => import('../views/ForbiddenView.vue'),
      meta: { title: '无访问权限' },
    },
    { path: '/teacher', component: () => import('../views/TeachingLiveView.vue') },
    { path: '/teaching', component: () => import('../views/TeachingLiveView.vue') },
    { path: '/teaching/tasks/:id', component: () => import('../views/TeachingTaskDetailView.vue'), meta: { title: '任务详情' } },
    { path: '/dashboard', component: () => import('../views/DashboardLiveView.vue') },
    { path: '/companion', component: () => import('../views/CompanionLiveView.vue') },
    { path: '/schools', component: () => import('../views/SchoolsLiveView.vue') },
    { path: '/schools/recommendations', component: () => import('../views/SchoolRecommendationsView.vue') },
    {
      path: '/search',
      component: () => import('../views/SearchView.vue'),
      meta: { title: '全局搜索' },
    },
    {
      path: '/practice/questions/:id',
      name: 'question-detail',
      component: () => import('../views/SearchResourceView.vue'),
      meta: { title: '题目详情', bizType: 'QUESTION' },
    },
    {
      path: '/courses/:source/:id',
      name: 'course-detail',
      component: () => import('../views/SearchResourceView.vue'),
      meta: { title: '课程详情', bizType: 'COURSE' },
    },
    {
      path: '/news/articles/:id',
      name: 'article-detail',
      component: () => import('../views/SearchResourceView.vue'),
      meta: { title: '文章详情', bizType: 'ARTICLE' },
    },
    {
      path: '/schools/:id',
      name: 'school-detail',
      component: () => import('../views/SearchResourceView.vue'),
      meta: { title: '学校详情', bizType: 'SCHOOL' },
    },
    {
      path: '/schools/:schoolId/majors/:id',
      name: 'major-detail',
      component: () => import('../views/SearchResourceView.vue'),
      meta: { title: '专业详情', bizType: 'MAJOR' },
    },
    { path: '/public-courses', component: () => import('../views/PublicCoursesLiveView.vue') },
    {
      path: '/professional-courses',
      component: () => import('../views/ProfessionalCoursesLiveView.vue'),
    },
    { path: '/qa', component: () => import('../views/QaLiveView.vue') },
    { path: '/practice', component: () => import('../views/PracticeLiveView.vue') },
    {
      path: '/wrong-book',
      component: () => import('../views/WrongBookView.vue'),
      meta: { title: '错题本复习' },
    },
    { path: '/planning', component: () => import('../views/PlanningLiveView.vue') },
    { path: '/exams', component: () => import('../views/ExamsLiveView.vue') },
    {
      path: '/exams/records',
      name: 'exams-records',
      component: () => import('../views/ExamsRecordsView.vue'),
      meta: { title: '我的作答' },
    },
    {
      path: '/exams/records/:id',
      name: 'exam-record-detail',
      component: () => import('../views/ExamRecordDetailView.vue'),
      meta: { title: '作答详情' },
    },
    { path: '/interview', component: () => import('../views/InterviewLiveView.vue') },
    { path: '/news', component: () => import('../views/NewsLiveView.vue') },
    { path: '/:pathMatch(.*)*', component: () => import('../views/NotFoundView.vue') },
  ],
});
router.beforeEach(async (to) => {
  const app = useAppStore();
  if (to.meta.public) return;
  if (!app.user && !app.sessionChecked && to.path !== '/login') {
    app.sessionChecked = true;
    try {
      app.user = await backend.currentUser();
    } catch {
      /* 401或服务不可用时明确进入登录页。 */
    }
  }
  if (!app.user && to.path !== '/login')
    return { path: '/login', query: { redirect: to.fullPath } };
  if (app.user && !allowedRolePath(app.user, to.path))
    return to.path === '/admin' ? '/forbidden' : roleHome(app.user);
  if (to.path === '/teaching' && app.user?.activeRole === 'STUDENT') {
    const id = to.query.taskId ?? to.query.task;
    if (typeof id === 'string' && id) return { path: '/teaching/tasks/' + encodeURIComponent(id), replace: true };
  }
  if (app.user?.activeRole === 'STUDENT') {
    try {
      await app.restoreTargetProgram();
    } catch {
      /* 页面展示具体读取错误，允许继续搜索。 */
    }
  }
});
router.afterEach((to) => {
  document.title = `${modules.find((m) => m.path === to.path)?.title || to.meta.title || '页面'} · 研途 AI`;
});
window.addEventListener('auth-expired', () => {
  const app = useAppStore();
  if (!app.user) return;
  app.clearSession();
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
      app.clearSession();
      await router.replace('/login');
    }
  } finally {
    refreshingPermissions = false;
  }
});
