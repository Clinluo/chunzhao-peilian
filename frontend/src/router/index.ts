import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

// W2-07 路由：登录/注册/简历列表；面试与社区路由随 W3/W5 端点补齐（见 docs/06 第 8 节）
const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      redirect: '/resumes'
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/student/LoginView.vue'),
      meta: { title: '登录', public: true }
    },
    {
      path: '/register',
      name: 'register',
      component: () => import('@/views/student/RegisterView.vue'),
      meta: { title: '注册', public: true }
    },
    {
      path: '/resumes',
      component: () => import('@/layouts/StudentLayout.vue'),
      meta: { requiresAuth: true },
      children: [
        {
          path: '',
          name: 'resumes',
          component: () => import('@/views/student/ResumesView.vue'),
          meta: { title: '我的简历' }
        }
      ]
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/resumes'
    }
  ]
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    // 已登录用户访问登录页直接进主页
    if (to.path === '/login' && auth.isAuthenticated) {
      return '/resumes'
    }
    return true
  }
  if (!auth.isAuthenticated) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.user) {
    try {
      await auth.loadMe()
    } catch {
      auth.reset()
      return { path: '/login', query: { redirect: to.fullPath } }
    }
  }
  return true
})

router.afterEach((to) => {
  const title = (to.meta.title as string | undefined) ?? ''
  document.title = title ? `${title} · 春招陪练` : '春招陪练'
})

export default router
