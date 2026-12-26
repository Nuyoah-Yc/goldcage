/* ============================================================
   品牌与全局配置：换品牌只改这里。
   ============================================================ */
export const APP = Object.freeze({
  name: 'GoldCage',
  /** 名称下面的小字，用于门户和登录页 */
  tagline: '远程桌面',
  shortName: '管理后台',
  subtitle: 'Admin Console',
  version: 'v1.0.0',
  copyright: `© ${new Date().getFullYear()} GoldCage`,
})

/* ── 导航 ─────────────────────────────────────────────────── */
export interface NavLeaf {
  key: string
  label: string
  icon: string
  path: string
}

/** 分组内的下级目录，可继续嵌套 */
export interface NavBranch {
  key: string
  label: string
  icon: string
  children: NavNode[]
}

export type NavNode = NavLeaf | NavBranch

export interface NavGroup {
  key: string
  label: string
  icon: string
  /** 顶层单页菜单（如工作台）没有分组标题 */
  single?: boolean
  /** 侧栏按层级渲染的节点 */
  nodes: NavNode[]
  /** 分组内全部页面（已展平），供命令面板、常用入口和登录落点使用 */
  items: NavLeaf[]
}

/* ── 业务行类型（与后端返回字段对应） ─────────────────────── */
export interface BaseRow {
  id: number
  status: number
  createTime?: string
  [key: string]: any
}

export interface Menu extends BaseRow {
  name: string
  parentId: number
  type: 'dir' | 'menu' | 'btn'
  icon?: string
  path?: string
  component?: string
  permission?: string
  visible?: number
  sort?: number
  children?: Menu[]
}

export interface Dept extends BaseRow {
  name: string
  parentId: number
  leader?: string
  phone?: string
  email?: string
  sort?: number
  memberCount?: number
  children?: Dept[]
}

/** 头像底色：由名称稳定映射，避免同一个人每次颜色不同 */
export const AVATAR_TINTS = ['#236de9', '#3f9d3a', '#4b5a63', '#2f8f9d', '#7a5cd6', '#c2603e']
