package com.scaffold.system.service

import com.scaffold.framework.security.PermissionResolver
import com.scaffold.system.mapper.AuthMapper
import org.springframework.stereotype.Service

@Service
class SystemPermissionResolver(private val authMapper: AuthMapper) : PermissionResolver {

    override fun hasPermission(username: String, permission: String): Boolean {
        val user = authMapper.selectUserByUsername(username)
        if (user == null || user.status != 1) {
            return false
        }
        return hasSuperAdminRole(user.id) || permission in authMapper.selectPermissions(user.id)
    }

    /** 该账号是否为启用状态的超级管理员。 */
    fun isSuperAdmin(username: String): Boolean {
        val user = authMapper.selectUserByUsername(username)
        return user != null && user.status == 1 && hasSuperAdminRole(user.id)
    }

    /** 该用户是否持有超级管理员角色，不考虑账号本身是否停用。 */
    fun hasSuperAdminRole(userId: Long?): Boolean = SUPER_ADMIN in authMapper.selectRoleCodes(userId)

    companion object {
        /** 超级管理员角色编码（sys_role.role_code），持有者不受权限码限制 */
        const val SUPER_ADMIN = "super_admin"
    }
}
