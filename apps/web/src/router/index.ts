import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('@/views/login/LoginView.vue'), meta: { title: '登录' } },
    {
      path: '/app',
      component: () => import('@/layouts/AppLayout.vue'),
      children: [
        { path: '', redirect: '/app/projects' },
        { path: 'projects', component: () => import('@/views/app/ProjectListView.vue'), meta: { title: '项目' } },
        { path: 'projects/:id', component: () => import('@/views/app/ProjectDetailView.vue'), meta: { title: '项目详情' } },
        { path: 'products', component: () => import('@/views/app/ProductIdLookupView.vue'), meta: { title: '商品' } },
        { path: 'projects/:id/product-ids', redirect: (to) => ({ path: '/app/products', query: { project: String(to.params.id) } }) },
        { path: 'reports', component: () => import('@/views/app/ReportListView.vue'), meta: { title: '报告' } },
        { path: 'reports/:id', component: () => import('@/views/app/ReportDetailView.vue'), meta: { title: '月度洞察' } },
        { path: 'guide', component: () => import('@/views/app/GuideView.vue'), meta: { title: '怎么用' } },
      ],
    },
    {
      path: '/admin',
      component: () => import('@/layouts/AdminLayout.vue'),
      children: [
        { path: '', redirect: '/admin/users' },
        { path: 'users', component: () => import('@/views/admin/UsersView.vue'), meta: { title: '用户' } },
        { path: 'llm', component: () => import('@/views/admin/LlmView.vue'), meta: { title: '模型配置' } },
        { path: 'datasource', component: () => import('@/views/admin/DataSourceView.vue'), meta: { title: '数据服务' } },
        { path: 'usage', component: () => import('@/views/admin/UsageView.vue'), meta: { title: '用量' } },
        { path: 'jobs', component: () => import('@/views/admin/JobsView.vue'), meta: { title: '任务' } },
        { path: 'dicts', component: () => import('@/views/admin/DictsView.vue'), meta: { title: '方面词典' } },
        { path: 'audit', component: () => import('@/views/admin/AuditView.vue'), meta: { title: '操作日志' } },
      ],
    },
    { path: '/', redirect: '/app/projects' },
  ],
})

router.afterEach((to) => {
  const page = typeof to.meta.title === 'string' ? to.meta.title : ''
  document.title = page ? page + ' · 产品洞察' : '产品洞察'
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.path === '/login') {
    return true
  }
  if (!auth.loggedIn) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.user) {
    try {
      await auth.fetchMe()
    } catch {
      auth.logout()
      return { path: '/login' }
    }
  }
  if (to.path.startsWith('/admin') && !auth.isAdmin) {
    return '/app/projects'
  }
  return true
})

export default router
