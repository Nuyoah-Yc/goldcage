package com.scaffold.system.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.mapper.AuthMapper
import com.scaffold.system.mapper.SysRoleMapper
import com.scaffold.system.mapper.SysUserMapper
import org.springframework.stereotype.Service

/**
 * 授权上限：除超级管理员外，任何人都不能给出自己没有的权限，也不能借重置密码进入权限更大的账号。
 * 只检查新增的部分，原来已有的授权可以原样保留，不影响修改名称等其他字段。
 */
@Service
class GrantGuard(
    private val authMapper: AuthMapper,
    private val roleMapper: SysRoleMapper,
    private val userMapper: SysUserMapper,
    private val permissionResolver: SystemPermissionResolver,
    private val dataScopeResolver: SystemDataScopeResolver,
) {

    /** 角色的菜单权限；[roleId] 为空表示新增角色。 */
    fun requireMenus(roleId: Long?, menuIds: List<Long>?) {
        if (menuIds.isNullOrEmpty() || unlimited()) return
        val kept = roleId?.let(roleMapper::selectRoleMenuIds).orEmpty().toSet()
        if (!ownMenus().containsAll(menuIds - kept)) throw BusinessException("不能授予自己没有的菜单或按钮权限")
    }

    /** 角色的数据权限；[dataScope]、[deptIds] 为空表示不修改。 */
    fun requireDataScope(roleId: Long?, dataScope: String?, deptIds: List<Long>?) {
        if (unlimited()) return
        val kept = roleId?.let(roleMapper::selectRoleDeptIds).orEmpty().toSet()
        val changed = dataScope?.takeIf { it != roleId?.let(roleMapper::selectRoleDataScope) }
        requireWithinOwnScope(changed, deptIds.orEmpty() - kept)
    }

    /** 用户的角色；[userId] 为空表示新增用户。 */
    fun requireRoles(userId: Long?, roleIds: List<Long>?) {
        if (roleIds.isNullOrEmpty() || unlimited()) return
        if (roleMapper.selectRoleIdByCode(SystemPermissionResolver.SUPER_ADMIN) in roleIds) {
            throw BusinessException("只有超级管理员才能授予超级管理员角色")
        }
        val added = roleIds - userId?.let(userMapper::selectUserRoleIds).orEmpty().toSet()
        if (added.isEmpty()) return
        val own = ownMenus()
        for (roleId in added) {
            if (!own.containsAll(roleMapper.selectRoleMenuIds(roleId))) throw BusinessException("不能分配权限超出自己的角色")
            requireWithinOwnScope(roleMapper.selectRoleDataScope(roleId), roleMapper.selectRoleDeptIds(roleId))
        }
    }

    /** 用户所在的部门：「本部门」类数据权限跟着部门走，把人调到范围外的部门等于扩大其数据范围。 */
    fun requireDept(userId: Long?, deptId: Long?) {
        if (deptId == null || unlimited()) return
        val scope = dataScopeResolver.resolve(currentUsername())
        if (scope.isAllScope || deptId in scope.deptIds) return
        if (deptId == userId?.let(userMapper::selectUserDeptId) || deptId == scope.userId?.let(userMapper::selectUserDeptId)) return
        throw BusinessException("只能选择自己数据权限范围内的部门")
    }

    /** 重置密码后就能以对方身份登录，所以对方的权限不能超出自己。 */
    fun requireNotStronger(userId: Long) {
        if (unlimited()) return
        if (!ownMenus().containsAll(authMapper.selectMenuIds(userId))) throw BusinessException("不能重置权限超出自己的账号")
    }

    fun unlimited(): Boolean = permissionResolver.isSuperAdmin(currentUsername())

    private fun ownMenus(): Set<Long> = authMapper.selectUserByUsername(currentUsername())?.id?.let(authMapper::selectMenuIds).orEmpty().toSet()

    private fun requireWithinOwnScope(dataScope: String?, deptIds: List<Long>) {
        val own = dataScopeResolver.resolve(currentUsername())
        if (own.isAllScope) return
        val allowed = when (dataScope) {
            "ALL" -> false
            "DEPT", "DEPT_AND_CHILD" -> own.deptIds.isNotEmpty()
            else -> true
        }
        if (!allowed || !own.deptIds.containsAll(deptIds)) throw BusinessException("不能授予超出自己范围的数据权限")
    }
}
