package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.booleanRow
import com.scaffold.common.util.defaultString
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.expandIds
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.pick
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.datascope.DataScope
import com.scaffold.framework.datascope.DataScopeContext
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.RoleWriteRequest
import com.scaffold.system.mapper.SysMenuMapper
import com.scaffold.system.mapper.SysRoleMapper
import com.scaffold.system.mapper.SysUserMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 角色管理与权限关系图。 */
@Service
class SysRoleService(
    private val mapper: SysRoleMapper,
    private val userMapper: SysUserMapper,
    private val menuMapper: SysMenuMapper,
    private val permissionResolver: SystemPermissionResolver,
    private val grantGuard: GrantGuard,
) {

    fun roles(query: PageQuery, keyword: String?, status: Int?): PageResult<Map<String, Any?>> {
        val total = mapper.countRoles(keyword, status)
        return PageResult.of(roleRows(mapper.selectRoles(keyword, status, query.orderBy(ROLE_ORDER, ROLE_SORTS), query.offset(), query.normalizedPageSize())), total, query)
    }

    /**
     * 权限关系图：角色、菜单与「用户-角色」关联一次返回，供溯源视图、菜单星图与问答规则在前端组合。
     * 用户节点只对有用户查询权限的账号返回，并遵守数据权限。
     */
    @DataScope
    fun permissionGraph(): Map<String, Any?> {
        val roles = roleRows(mapper.selectRoles(null, null, PageQuery().orderBy(ROLE_ORDER), 0, EXPORT_LIMIT))
            .map { it.pick("id", "name", "code", "dataScope", "status", "builtin", "userCount", "menuIds") }
        val menus = menuMapper.selectMenus(null, null)
            .map { it.pick("id", "parentId", "name", "type", "icon", "path", "permission", "sort", "visible", "status") }
        val canSeeUsers = permissionResolver.hasPermission(currentUsername(), "system:user:list")
        val users = if (canSeeUsers) userMapper.selectGraphUsers(DataScopeContext.current()) else emptyList()
        val userIds = users.mapTo(HashSet()) { numberAsLong(it["id"]) }
        val userRoles = if (canSeeUsers) {
            userMapper.selectUserRoleLinks()
                .filter { numberAsLong(it["userId"]) in userIds }
                .map { listOf(numberAsLong(it["userId"]), numberAsLong(it["roleId"])) }
        } else {
            emptyList()
        }
        return linkedMapOf(
            "users" to users,
            "roles" to roles,
            "menus" to menus,
            "userRoles" to userRoles,
            "usersVisible" to canSeeUsers,
        )
    }

    fun roleMenus(roleId: Long): Map<String, Any?> = mapOf("menuIds" to mapper.selectRoleMenuIds(roleId))

    fun exportRoles(query: PageQuery, keyword: String?, status: Int?): ByteArray = excelOf(
        "角色",
        listOf("角色名称", "权限字符", "数据权限", "状态", "创建时间", "备注"),
        mapper.selectRoles(keyword, status, query.orderBy(ROLE_ORDER, ROLE_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(row["name"], row["code"], row["dataScope"], statusText(row["status"]), row["createTime"], row["remark"])
        },
    )

    @Transactional
    fun createRole(request: RoleWriteRequest): IdResponse {
        val name = requireText(request.name, "角色名称不能为空")
        val code = requireText(request.code, "角色编码不能为空")
        if (mapper.countRoleCode(code, null) > 0) {
            throw BusinessException("角色编码已存在")
        }
        grantGuard.requireMenus(null, request.menuIds)
        grantGuard.requireDataScope(null, request.dataScope, request.deptIds)
        val row = linkedMapOf<String, Any?>(
            "name" to name,
            "code" to code,
            "dataScope" to defaultString(request.dataScope, "SELF"),
            "sort" to (request.sort ?: 0),
            "status" to (request.status ?: 1),
            "remark" to request.remark,
        )
        mapper.insertRole(row, currentUsername())
        val roleId = numberAsLong(row["id"])
        replaceRoleMenus(roleId, request.menuIds)
        replaceRoleDepts(roleId, request.deptIds)
        return IdResponse(roleId)
    }

    @Transactional
    fun updateRole(id: Long, request: RoleWriteRequest) {
        grantGuard.requireMenus(id, request.menuIds)
        grantGuard.requireDataScope(id, trimToNull(request.dataScope), request.deptIds)
        val row = mapOf(
            "name" to trimToNull(request.name),
            "dataScope" to trimToNull(request.dataScope),
            "sort" to request.sort,
            "status" to request.status,
            "remark" to request.remark,
        )
        if (mapper.updateRole(id, row, currentUsername()) == 0) {
            throw BusinessException("角色不存在、已删除或为内置角色")
        }
        request.menuIds?.let { replaceRoleMenus(id, it) }
        request.deptIds?.let { replaceRoleDepts(id, it) }
    }

    @Transactional
    fun deleteRole(id: Long) {
        if (mapper.countRoleUsers(id) > 0) {
            throw BusinessException("角色已分配用户，不能删除")
        }
        mapper.deleteRoleMenus(id)
        mapper.deleteRoleDepts(id)
        if (mapper.softDeleteRole(id, currentUsername()) == 0) {
            throw BusinessException("角色不存在、已删除或为内置角色")
        }
    }

    private fun roleRows(rows: List<Map<String, Any?>>): List<Map<String, Any?>> =
        rows.map { booleanRow(it, "builtin").expandIds("menuIds", "deptIds") }

    private fun replaceRoleMenus(roleId: Long, menuIds: List<Long>?) {
        mapper.deleteRoleMenus(roleId)
        menuIds?.forEach { mapper.insertRoleMenu(roleId, it) }
    }

    private fun replaceRoleDepts(roleId: Long, deptIds: List<Long>?) {
        mapper.deleteRoleDepts(roleId)
        deptIds?.forEach { mapper.insertRoleDept(roleId, it) }
    }

    companion object {
        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        internal const val ROLE_ORDER = "r.sort, r.id"
        private val ROLE_SORTS = mapOf(
            "name" to "r.role_name", "code" to "r.role_code", "status" to "r.status", "createTime" to "r.create_time",
        )
    }
}
