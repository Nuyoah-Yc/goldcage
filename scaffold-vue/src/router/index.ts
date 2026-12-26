import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { ApiError, authSession, setUnauthorizedHandler } from '@/api'
import { authed, clearSession, dynamicRoutes, loadRoutes, navGroups, refreshUser, sessionVersion, setSessionRouteReset } from '@/composables/auth'
import { pushToast } from '@/composables/toast'
import { APP } from '@/data'
import AppShell from '@/components/layout/AppShell.vue'
// 服务不可用时可能也取不到分包，所以随首屏一起加载
import Unavailable from '@/views/Unavailable.vue'

const staticRoutes: RouteRecordRaw[] = [
  // 门户首页。已登录时 / 直接进入自己的页面，/portal 始终显示门户
  { path: '/', alias: '/portal', name: 'portal', component: () => import('@/views/portal/Portal.vue'), meta: { public: true } },
  { path: '/my', name: 'my', component: () => import('@/views/portal/MyDesktops.vue'), meta: { title: '我的桌面' } },
  { path: '/login', name: 'login', component: () => import('@/views/Login.vue'), meta: { public: true, title: '登录' } },
  { path: '/unavailable', name: 'unavailable', component: Unavailable, meta: { public: true, title: '服务暂时不可用' } },
  {
    path: '/',
    name: 'root',
    component: AppShell,
    children: [
      { path: ':pathMatch(.*)*', name: 'not-found', component: () => import('@/views/NotFound.vue'), meta: { title: '页面不存在' } },
    ],
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes: staticRoutes,
})

let routesReady = false
let routeLoad: Promise<boolean> | null = null
let cancelRouteLoad: (() => void) | null = null
const removeRoutes: Array<() => void> = []

/** 登录后的落点：有后台菜单的去第一个菜单，其他人去「我的桌面」 */
export function homePath() {
  return navGroups.value[0]?.items[0]?.path ?? '/my'
}

export function resetRoutes() {
  removeRoutes.splice(0).forEach(remove => remove())
  routesReady = false
  cancelRouteLoad?.()
  cancelRouteLoad = null
  routeLoad = null
}
setSessionRouteReset(resetRoutes)

async function ensureRoutes() {
  if (routesReady) return true
  if (routeLoad) return routeLoad
  const version = sessionVersion.value
  const cancelled = new Promise<boolean>(resolve => { cancelRouteLoad = () => resolve(false) })
  const task = Promise.race([cancelled, (async () => {
    await Promise.all([loadRoutes(), refreshUser()])
    if (version !== sessionVersion.value || !authed.value) return false
    dynamicRoutes.value.forEach(route => removeRoutes.push(router.addRoute('root', route)))
    routesReady = true
    return true
  })()])
  routeLoad = task
  try {
    return await task
  } finally {
    if (routeLoad === task) {
      routeLoad = null
      cancelRouteLoad = null
    }
  }
}

router.beforeEach(async (to) => {
  if (to.meta.public && !(authed.value && to.path === '/')) {
    return authed.value && to.name === 'login' ? { path: '/' } : true
  }
  if (!authed.value) {
    return { name: 'login', query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined }
  }
  if (!routesReady) {
    const version = sessionVersion.value
    try {
      if (!await ensureRoutes()) return false
    } catch (error) {
      if (version !== sessionVersion.value) return false
      // 后端正在重启或网络中断，登录仍然有效，等恢复后继续
      if (!(error instanceof ApiError) || error.status >= 500) return { name: 'unavailable', query: { redirect: to.fullPath }, replace: true }
      clearSession()
      pushToast('菜单加载失败，请重新登录', 'danger')
      return { name: 'login' }
    }
    // 动态路由刚注册：按原地址重新解析，保留查询参数（深链如 ?trace=user:1）
    return to.path === '/' ? { path: homePath(), replace: true } : { path: to.path, query: to.query, hash: to.hash, replace: true }
  }
  if (to.path === '/') return { path: homePath(), replace: true }
  // 没有任何后台页面的账号不显示空的后台外壳
  if (to.matched[0]?.name === 'root' && !dynamicRoutes.value.length) return { path: '/my', replace: true }
  return true
})

router.afterEach((to) => {
  const title = to.meta.title as string | undefined
  document.title = title ? `${title} · ${APP.name}` : APP.name
})

let redirecting = false
function leave(message: string) {
  if (redirecting || !authed.value) return
  redirecting = true
  clearSession()
  pushToast(message, 'info')
  router.replace({ name: 'login', query: { redirect: router.currentRoute.value.fullPath } }).finally(() => { redirecting = false })
}

// 任一接口返回 401：清理登录态并回到登录页
setUnauthorizedHandler(() => leave('登录已过期，请重新登录'))

// 选择「记住登录状态」时各标签页共用登录信息：在别的标签页退出后，这里也回到登录页。
// 保存登录信息是先清空再写入，稍等一下再判断，避免把刷新当成退出
let storageTimer = 0
window.addEventListener('storage', () => {
  window.clearTimeout(storageTimer)
  storageTimer = window.setTimeout(() => { if (!authSession.isAuthenticated()) leave('已在其他页面退出登录') }, 500)
})

// 后台更新后，旧页面要用的分包已不存在，点菜单会没有反应：整页打开目标地址，取得新版本
const RELOAD_KEY = 'scaffold.reloadedAt'
let chunkFailed = false
window.addEventListener('vite:preloadError', () => { chunkFailed = true })
router.onError((_error, to) => {
  if (!chunkFailed) return
  chunkFailed = false
  // 刚刷新过仍然失败，说明不是版本问题，不再反复刷新
  if (Date.now() - Number(sessionStorage.getItem(RELOAD_KEY) ?? 0) < 30_000) return pushToast('页面加载失败，请检查网络后重试', 'danger')
  sessionStorage.setItem(RELOAD_KEY, String(Date.now()))
  window.location.assign(to.fullPath)
})

export default router
