package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.defaultString
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.requireText
import com.scaffold.common.util.treeOf
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.MenuWriteRequest
import com.scaffold.system.mapper.SysMenuMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 菜单管理。 */
@Service
class SysMenuService(private val mapper: SysMenuMapper, private val grantGuard: GrantGuard) {

    fun menus(keyword: String?, status: Int?): List<Map<String, Any?>> = treeOf(mapper.selectMenus(keyword, status))

    fun exportMenus(keyword: String?, status: Int?): ByteArray = excelOf(
        "菜单",
        listOf("菜单名称", "类型", "图标", "路由地址", "组件路径", "权限标识", "排序", "状态"),
        mapper.selectMenus(keyword, status).map { row ->
            listOf(
                row["name"], row["type"], row["icon"], row["path"], row["component"], row["permission"],
                row["sort"], statusText(row["status"]),
            )
        },
    )

    @Transactional
    fun createMenu(request: MenuWriteRequest): IdResponse {
        val name = requireText(request.name, "菜单名称不能为空")
        requireValidPath(defaultString(request.type, "menu"), request.path)
        val row = linkedMapOf<String, Any?>(
            "parentId" to (request.parentId ?: 0L),
            "name" to name,
            "type" to defaultString(request.type, "menu"),
            "icon" to request.icon,
            "path" to request.path,
            "component" to request.component,
            "permission" to request.permission,
            "sort" to (request.sort ?: 0),
            "visible" to (request.visible ?: 1),
            "status" to (request.status ?: 1),
        )
        mapper.insertMenu(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    /** 首页地址由系统决定，菜单占用根路径会让页面反复跳转。 */
    private fun requireValidPath(type: String, path: String?) {
        if (type == "menu" && path != null && path.trim().trim('/').isEmpty()) throw BusinessException("菜单的路由地址不能为空或根路径")
    }

    @Transactional
    fun updateMenu(id: Long, request: MenuWriteRequest) {
        val menus = mapper.selectMenus(null, null).associateBy { numberAsLong(it["id"]) }
        val current = menus[id] ?: throw BusinessException("菜单不存在")
        requireValidPath(trimToNull(request.type) ?: current["type"].toString(), request.path)
        // 改掉权限标识，等于让已有这个菜单的角色凭空得到另一项权限
        if (request.permission != null && request.permission != current["permission"]?.toString().orEmpty() && !grantGuard.unlimited()) {
            throw BusinessException("只有超级管理员才能修改权限标识")
        }
        if (request.status == 0 && current["permission"] == "system:menu:list") {
            throw BusinessException("停用菜单管理后无法再从页面恢复，不能停用")
        }
        request.parentId?.takeIf { it != 0L }?.let { parentId ->
            if (parentId !in menus) throw BusinessException("上级菜单不存在")
            val ancestors = generateSequence(parentId) { menus[it]?.get("parentId")?.let(::numberAsLong)?.takeIf { up -> up != 0L } }
            if (ancestors.take(menus.size + 1).any { it == id }) throw BusinessException("上级菜单不能是自己或自己的下级")
        }
        val row = mapOf(
            "parentId" to request.parentId,
            "name" to trimToNull(request.name),
            "type" to trimToNull(request.type),
            "icon" to request.icon,
            "path" to request.path,
            "component" to request.component,
            "permission" to request.permission,
            "sort" to request.sort,
            "visible" to request.visible,
            "status" to request.status,
        )
        if (mapper.updateMenu(id, row, currentUsername()) == 0) {
            throw BusinessException("菜单不存在")
        }
    }

    @Transactional
    fun deleteMenu(id: Long) {
        if (mapper.countMenuChildren(id) > 0) {
            throw BusinessException("存在子菜单，不能删除")
        }
        if (mapper.countMenuRoles(id) > 0) {
            throw BusinessException("菜单已分配角色，不能删除")
        }
        if (mapper.deleteMenu(id) == 0) {
            throw BusinessException("菜单不存在")
        }
    }
}
