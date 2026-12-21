import { createRouter, createWebHistory } from 'vue-router'
const routes = [
  { path: '/login', component: () => import('../views/LoginView.vue'), meta: { public: true } },
  { path: '/', redirect: '/dashboard' },
  { path: '/dashboard', component: () => import('../views/DashboardView.vue') },
  { path: '/projects', component: () => import('../views/ProjectsView.vue') },
  { path: '/runs', component: () => import('../views/RunsView.vue') },
  { path: '/approvals', component: () => import('../views/ApprovalsView.vue') }
]
const router = createRouter({ history: createWebHistory(), routes })
router.beforeEach((to) => { if (!to.meta.public && !localStorage.getItem('forgecore.accessToken')) return '/login' })
export default router
