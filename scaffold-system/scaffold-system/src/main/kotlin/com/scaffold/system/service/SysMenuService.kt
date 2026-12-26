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
class SysMenuService(private val mapper: SysMenuMapper) {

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

    @Transactional
    fun updateMenu(id: Long, request: MenuWriteRequest) {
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
