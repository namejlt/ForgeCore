import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  { path: '/login', component: () => import('../views/LoginView.vue'), meta: { public: true, title: '登录' } },
  { path: '/', redirect: '/dashboard' },
  { path: '/dashboard', component: () => import('../views/WorkbenchView.vue'), meta: { title: '对话工作台' } },
  { path: '/workbench', redirect: '/dashboard' },
  { path: '/projects', component: () => import('../views/ProjectsView.vue'), meta: { title: '项目与本地 Git' } },
  { path: '/requirements', component: () => import('../views/RequirementsView.vue'), meta: { title: '需求与任务' } },
  { path: '/artifacts', component: () => import('../views/ArtifactsView.vue'), meta: { title: '产物中心' } },
  { path: '/agents', component: () => import('../views/AgentsView.vue'), meta: { title: 'Agent 与 CLI' } },
  { path: '/workflows', component: () => import('../views/WorkflowsView.vue'), meta: { title: '流程编排', fullBleed: true } },
  { path: '/templates', component: () => import('../views/TemplatesView.vue'), meta: { title: '流程模板库' } },
  { path: '/runs', component: () => import('../views/RunsView.vue'), meta: { title: '运行记录' } },
  { path: '/schedules', component: () => import('../views/SchedulesView.vue'), meta: { title: '定时计划' } },
  { path: '/approvals', component: () => import('../views/ApprovalsView.vue'), meta: { title: '待我确认' } },
  { path: '/quality', component: () => import('../views/QualityView.vue'), meta: { title: '质量门禁' } },
  { path: '/delivery', component: () => import('../views/DeliveryView.vue'), meta: { title: '交付发布' } },
  { path: '/knowledge', component: () => import('../views/KnowledgeView.vue'), meta: { title: '知识库' } },
  { path: '/reviews', component: () => import('../views/CodeReviewsView.vue'), meta: { title: '代码评审' } },
  { path: '/audit', component: () => import('../views/AuditView.vue'), meta: { title: '审计与统计' } },
  { path: '/help', component: () => import('../views/HelpView.vue'), meta: { title: '使用说明' } },
]

const router = createRouter({ history: createWebHistory(), routes })
router.beforeEach((to) => {
  if (!to.meta.public && !localStorage.getItem('forgecore.accessToken')) return '/login'
})
export default router
