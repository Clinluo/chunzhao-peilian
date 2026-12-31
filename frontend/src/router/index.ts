import { createRouter, createWebHistory } from 'vue-router'

// 路由骨架：W2 起按 docs/06 第 8 节逐步补齐页面
const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      redirect: '/login'
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/student/LoginView.vue'),
      meta: { title: '登录', public: true }
    }
  ]
})

router.afterEach((to) => {
  const title = (to.meta.title as string | undefined) ?? ''
  document.title = title ? `${title} · 春招陪练` : '春招陪练'
})

export default router
