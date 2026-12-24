import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '@/store/auth'

const routes = [
  { path: '/login', name: 'login', component: () => import('@/views/Login.vue'), meta: { public: true, title: '登录' } },
  {
    path: '/',
    component: () => import('@/layout/MainLayout.vue'),
    redirect: '/overview',
    children: [
      { path: 'overview', name: 'overview', component: () => import('@/views/Overview.vue'), meta: { title: '经营总览' } },
      { path: 'boards', name: 'boards', component: () => import('@/views/Boards.vue'), meta: { title: '系统看板' } },
      { path: 'axis', name: 'axis', component: () => import('@/views/Axis.vue'), meta: { title: '业务全轴' } },
      { path: 'approvals', name: 'approvals', component: () => import('@/views/Approvals.vue'), meta: { title: '审批中心' } },
      { path: 'announcements', name: 'announcements', component: () => import('@/views/Announcements.vue'), meta: { title: '公告中心' } },
      { path: 'feedback', name: 'feedback', component: () => import('@/views/Feedback.vue'), meta: { title: '留言反馈' } },
      { path: 'dispatches', name: 'dispatches', component: () => import('@/views/Dispatches.vue'), meta: { title: '督办台账' } },
      { path: 'xiaoche', name: 'xiaoche', component: () => import('@/views/Xiaoche.vue'), meta: { title: '小澈' } },
      { path: 'settings', name: 'settings', component: () => import('@/views/Settings.vue'), meta: { title: '系统设置' } },
    ],
  },
  { path: '/:pathMatch(.*)*', redirect: '/overview' },
]

const router = createRouter({
  history: createWebHashHistory('/boss/'),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach((to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    if (to.path === '/login' && auth.token) return '/overview'
    return true
  }
  if (!auth.token) {
    return { path: '/login', query: to.fullPath && to.fullPath !== '/overview' ? { redirect: to.fullPath } : {} }
  }
  document.title = `${to.meta.title || ''} · 总经理经营调度台`
  return true
})

export default router
