package com.scaffold.system.domain

/**
 * 路由菜单查询行（sys_menu），用于组装前端路由树。
 *
 * @property id 菜单 ID
 * @property parentId 上级菜单 ID，0 为根
 * @property menuName 菜单名称
 * @property menuType 类型：dir 目录、menu 菜单、btn 按钮
 * @property icon 图标
 * @property path 路由地址
 * @property component 前端组件路径
 * @property permission 权限标识
 * @property sort 排序
 * @property visible 是否在导航中显示：1 显示，0 隐藏
 */
class MenuRow {
    var id: Long? = null
    var parentId: Long? = null
    var menuName: String? = null
    var menuType: String? = null
    var icon: String? = null
    var path: String? = null
    var component: String? = null
    var permission: String? = null
    var sort: Int? = null
    var visible: Int? = null
}
