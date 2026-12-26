import { ref, type Component } from 'vue'
import type { RouteRecordRaw } from 'vue-router'
import { ApiError, authApi, authSession, type CurrentUser, type LoginRequest } from '@/api'
import { setPermissions } from '@/directives/permission'
import type { NavGroup } from '@/data'
import { buildNavigation, modulePageKey } from '@/utils/nav'
import { clearDictCache } from './dict'
import { clearDeptCache } from './dept'
import { followDefaultTheme } from './appearance'

/* ============================================================
   登录态、权限与动态菜单。
   菜单与路由完全来自后端 /api/auth/routes（sys_menu 表），
   前端只维护「组件标识 → 页面组件」的映射。
   ============================================================ */

export const authed = ref<boolean>(authSession.isAuthenticated())
export const currentUser = ref<CurrentUser | null>(authSession.user() as CurrentUser | null)
export const navGroups = ref<NavGroup[]>([])
export const dynamicRoutes = ref<RouteRecordRaw[]>([])
export const sessionVersion = ref(0)
/** 页面组件标识 → 当前账号可访问的路由路径（如 monitor/operlog/index → /monitor/operlog） */
export const componentPaths = ref<Record<string, string>>({})

/** 当前账号可访问时返回该页面路径，否则 null；跨页跳转统一走这里，避免写死菜单路径 */
export function pathOf(component: string) {
  return componentPaths.value[component] ?? null
}
let resetSessionRoutes: (() => void) | undefined

/** 由路由入口注册，外壳只通过 logout 清理会话，避免循环导入路由。 */
export function setSessionRouteReset(handler: () => void) {
  resetSessionRoutes = handler
}

// 刷新页面后先用本地缓存的权限，随后由 refreshUser() 以服务端为准
setPermissions(currentUser.value?.permissions ?? [])

/** 内置页面：sys_menu.component 的取值 → 页面。业务页面放在 src/modules/<业务>/views 下，无需在此登记 */
const COMPONENT_MAP: Record<string, () => Promise<{ default: Component }>> = {
  'dashboard/index': () => import('@/views/Dashboard.vue'),
  'system/user/index': () => import('@/views/system/Users.vue'),
  'system/role/index': () => import('@/views/system/Roles.vue'),
  'system/menu/index': () => import('@/views/system/Menus.vue'),
  'system/dept/index': () => import('@/views/system/Depts.vue'),
  'system/post/index': () => import('@/views/system/Posts.vue'),
  'system/dict/index': () => import('@/views/system/Dict.vue'),
  'system/config/index': () => import('@/views/system/Configs.vue'),
  'system/file/index': () => import('@/views/system/Files.vue'),
  'monitor/operlog/index': () => import('@/views/monitor/OperLog.vue'),
  'monitor/loginlog/index': () => import('@/views/monitor/LoginLog.vue'),
}

/** 业务页面按文件位置自动登记，标识相同时优先于内置页面 */
const MODULE_PAGES = import.meta.glob<{ default: Component }>('@/modules/*/views/**/*.vue')
for (const [file, page] of Object.entries(MODULE_PAGES)) {
  const key = modulePageKey(file)
  if (key) COMPONENT_MAP[key] = page
}

export async function loadRoutes() {
  const version = sessionVersion.value
  const data = await authApi.routes()
  if (version !== sessionVersion.value) return
  const { groups, pages, missing } = buildNavigation(data.routes, component => component in COMPONENT_MAP)
  if (import.meta.env.DEV && missing.length) console.warn('以下菜单的组件标识没有对应页面，不会显示：', missing)
  navGroups.value = groups
  dynamicRoutes.value = pages.map(page => ({
    path: page.path.replace(/^\//, ''),
    name: page.name,
    component: COMPONENT_MAP[page.component],
    meta: { title: page.title, crumbs: page.crumbs, navKey: page.navKey },
  }))
  componentPaths.value = Object.fromEntries(pages.map(page => [page.component, page.path]))
}

/** 以服务端为准刷新当前用户与权限码 */
export async function refreshUser() {
  const version = sessionVersion.value
  const user = await authApi.me()
  if (version !== sessionVersion.value) return user
  currentUser.value = user
  setPermissions(user.permissions ?? [])
  followDefaultTheme(user.defaultTheme)
  const token = authSession.token()
  if (token) authSession.save({ token, expiresIn: remainingSeconds() }, user, authSession.isRemembered())
  return user
}

function remainingSeconds() {
  return Math.max(60, Math.round((authSession.expiresAt() - Date.now()) / 1000))
}

export async function login(credentials: LoginRequest, remember: boolean) {
  clearSession()
  const version = sessionVersion.value
  try {
    const loginResponse = await authApi.login(credentials)
    if (version !== sessionVersion.value) throw new Error('登录状态已变化，请重新登录')
    authSession.save(loginResponse, { username: credentials.username, nickname: credentials.username }, remember)
    const user = await authApi.me()
    if (version !== sessionVersion.value) throw new Error('登录状态已变化，请重新登录')
    authSession.save(loginResponse, user, remember)
    currentUser.value = user
    setPermissions(user.permissions ?? [])
    followDefaultTheme(user.defaultTheme)
    authed.value = true
    return user
  } catch (error) {
    if (version === sessionVersion.value) clearSession()
    throw error
  }
}

export function clearSession() {
  sessionVersion.value += 1
  authed.value = false
  resetSessionRoutes?.()
  currentUser.value = null
  navGroups.value = []
  dynamicRoutes.value = []
  componentPaths.value = {}
  setPermissions([])
  authSession.clear()
  clearDictCache()
  clearDeptCache()
}

export async function logout() {
  // 先捕获旧 token 发出退出请求，再同步清理；慢请求不能留下旧菜单或清掉新会话。
  const task = authSession.isAuthenticated() ? authApi.logout() : Promise.resolve()
  clearSession()
  try {
    await task
  } catch (error) {
    if (!(error instanceof ApiError && error.code === 401)) console.warn('logout failed', error)
  }
}
