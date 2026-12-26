import type { RouteItem } from '../api/auth.ts'
import type { NavBranch, NavGroup, NavLeaf, NavNode } from '../data/index.ts'

/* ============================================================
   菜单树 → 侧栏导航 + 页面路由。
   - 目录可以多级嵌套；顶层目录是分组，更深的目录是可展开的分支
   - 隐藏菜单和带参数的路径（如 /crm/customer/:id）只注册路由、不进导航，
     打开时高亮最近的可见上级页面
   ============================================================ */

export interface PageRoute {
  path: string
  name: string
  component: string
  title: string
  /** 上级目录 / 页面名称，用于面包屑 */
  crumbs: string[]
  /** 打开该页面时侧栏高亮的导航项 */
  navKey: string
}

export interface Navigation {
  groups: NavGroup[]
  pages: PageRoute[]
  /** 菜单已配置、但前端没有对应页面的组件标识 */
  missing: string[]
}

/** 路由名由路径推导：/system/user → system-user */
export function routeNameOf(path: string) {
  return path.replace(/^\/+|\/+$/g, '').replace(/\//g, '-') || 'home'
}

export function normalizePath(path?: string) {
  if (!path) return ''
  return path.startsWith('/') ? path : `/${path}`
}

/** 业务页面文件 → 组件标识：/src/modules/crm/views/customer/index.vue → crm/customer/index */
export function modulePageKey(file: string) {
  const match = /\/modules\/([^/]+)\/views\/(.+)\.vue$/.exec(file)
  return match ? `${match[1]}/${match[2]}` : null
}

export const isBranch = (node: NavNode): node is NavBranch => 'children' in node

export function leavesOf(nodes: NavNode[]): NavLeaf[] {
  return nodes.flatMap(node => (isBranch(node) ? leavesOf(node.children) : [node]))
}

export function buildNavigation(tree: RouteItem[], isRegistered: (component: string) => boolean): Navigation {
  const pages: PageRoute[] = []
  const missing: string[] = []

  function walk(node: RouteItem, crumbs: string[], parentKey: string | null, hidden: boolean): NavNode[] {
    const path = normalizePath(node.path)
    const shown = !hidden && node.visible !== false && !path.includes(':')
    const isPage = Boolean(path && node.component && isRegistered(node.component))
    if (node.component && !isRegistered(node.component)) missing.push(node.component)

    const key = routeNameOf(path)
    if (isPage) {
      pages.push({ path, name: key, component: node.component!, title: node.name, crumbs, navKey: shown ? key : parentKey ?? key })
    }
    const children = (node.children ?? [])
      .flatMap(child => walk(child, [...crumbs, node.name], isPage && shown ? key : parentKey, !shown))
    if (!shown) return []
    if (isPage) return [{ key, label: node.name, icon: node.icon || 'file', path }, ...children]
    return children.length ? [{ key: `branch-${node.id ?? node.name}`, label: node.name, icon: node.icon || 'file', children }] : []
  }

  const groups = tree.flatMap((node): NavGroup[] => {
    const nodes = walk(node, [], null, false)
    const [first] = nodes
    if (!first) return []
    if (isBranch(first)) {
      return [{ key: `group-${node.id ?? node.name}`, label: first.label, icon: first.icon, nodes: first.children, items: leavesOf(first.children) }]
    }
    return [{ key: first.key, label: first.label, icon: first.icon, single: nodes.length === 1, nodes, items: leavesOf(nodes) }]
  })
  return { groups, pages, missing }
}
