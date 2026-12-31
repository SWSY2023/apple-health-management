import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  scrollBehavior(_to, _from, savedPosition) {
    return savedPosition ?? { top: 0 }
  },
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/login/LoginView.vue'),
      meta: { public: true, title: '登录' },
    },
    {
      path: '/',
      component: () => import('@/layout/AppLayout.vue'),
      redirect: '/dashboard',
      children: [
        {
          path: 'dashboard',
          name: 'dashboard',
          component: () => import('@/views/dashboard/DashboardView.vue'),
          meta: { title: '健康总览' },
        },
        {
          path: 'weight',
          name: 'weight',
          component: () => import('@/views/weightManagement/WeightManagementView.vue'),
          meta: { title: '身体趋势' },
        },
        {
          path: 'activity',
          name: 'activity',
          component: () => import('@/views/activity/ActivityView.vue'),
          meta: { title: '运动活动' },
        },
        {
          path: 'sleep',
          name: 'sleep',
          component: () => import('@/views/activity/SleepView.vue'),
          meta: { title: '睡眠' },
        },
        {
          path: 'insights',
          name: 'insights',
          component: () => import('@/views/insights/InsightsView.vue'),
          meta: { title: '健康统计' },
        },
        {
          path: 'fatloss',
          name: 'fatloss',
          component: () => import('@/views/fatloss/FatLossView.vue'),
          meta: { title: '减脂管理' },
        },
        {
          path: 'sync',
          name: 'sync',
          component: () => import('@/views/dataSync/DataSyncView.vue'),
          meta: { title: '数据同步' },
        },
      ],
    },
  ],
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  // 公开页也检查会话：整页刷新后内存状态为空，避免已登录用户看到登录页后重复登录触发 403。
  await auth.checkSession()
  if (to.meta.public) {
    return auth.authenticated ? { path: '/' } : true
  }
  if (!auth.authenticated && !auth.sessionError) {
    return { path: '/login', query: to.fullPath === '/' ? {} : { redirect: to.fullPath } }
  }
  return true
})

router.afterEach((to) => {
  const title = to.meta.title as string | undefined
  document.title = title ? `${title} · 健康管理` : '健康管理'
})

export default router
