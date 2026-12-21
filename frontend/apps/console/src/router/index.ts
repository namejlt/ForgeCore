import { createRouter, createWebHistory } from 'vue-router'
const routes = [
  { path: '/login', component: () => import('../views/LoginView.vue'), meta: { public: true } },
  { path: '/', redirect: '/dashboard' },
  { path: '/dashboard', component: () => import('../views/DashboardView.vue') },
  { path: '/projects', component: () => import('../views/ProjectsView.vue') },
  { path: '/requirements', component: () => import('../views/RequirementsView.vue') },
  { path: '/artifacts', component: () => import('../views/ArtifactsView.vue') },
  { path: '/agents', component: () => import('../views/AgentsView.vue') },
  { path: '/workflows', component: () => import('../views/WorkflowsView.vue') },
  { path: '/runs', component: () => import('../views/RunsView.vue') },
  { path: '/approvals', component: () => import('../views/ApprovalsView.vue') },
  { path: '/quality', component: () => import('../views/QualityView.vue') },
  { path: '/delivery', component: () => import('../views/DeliveryView.vue') },
  { path: '/knowledge', component: () => import('../views/KnowledgeView.vue') },
  { path: '/reviews', component: () => import('../views/CodeReviewsView.vue') },
  { path: '/audit', component: () => import('../views/AuditView.vue') },
]
const router = createRouter({ history: createWebHistory(), routes })
router.beforeEach((to) => { if (!to.meta.public && !localStorage.getItem('forgecore.accessToken')) return '/login' })
export default router
