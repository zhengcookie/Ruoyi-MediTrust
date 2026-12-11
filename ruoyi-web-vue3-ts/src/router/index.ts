import { createRouter, createWebHistory } from 'vue-router'
import constantRoutes from './constantRoutes'
import { getToken } from '@/utils/auth'

// 创建 Vue Router 实例
const router = createRouter({
  history: createWebHistory("/"), // 使用固定的base路径
  routes: constantRoutes,
})

// 会话守卫：患者/医生工作台必须有 token。
// 服务端仍然独立鉴权，这里只是避免未登录页面发出注定 401 的请求。
const AUTH_REQUIRED_PREFIXES = ['/patient', '/doctor']

router.beforeEach((to: any, _from: any, next: any) => {
  const needAuth = AUTH_REQUIRED_PREFIXES.some((prefix) => to.path.startsWith(prefix))
  if (needAuth && !getToken()) {
    next('/login')
    return
  }
  next()
})

export default router
