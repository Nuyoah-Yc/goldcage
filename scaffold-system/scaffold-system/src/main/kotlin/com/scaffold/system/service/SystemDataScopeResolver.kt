package com.scaffold.system.service

import com.scaffold.common.util.numberAsLongOrNull
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.datascope.DataScopeResolver
import com.scaffold.system.mapper.SysDeptMapper
import com.scaffold.system.mapper.SysRoleMapper
import com.scaffold.system.mapper.SysUserMapper
import org.springframework.stereotype.Service

@Service
class SystemDataScopeResolver(
    private val userMapper: SysUserMapper,
    private val roleMapper: SysRoleMapper,
    private val deptMapper: SysDeptMapper,
) : DataScopeResolver {

    override fun resolve(username: String?): DataScopeCriteria {
        if (username.isNullOrBlank()) {
            return DataScopeCriteria.selfOnly(null)
        }
        val user = userMapper.selectUserProfileByUsername(username)
        val userId = numberAsLongOrNull(user?.get("id")) ?: return DataScopeCriteria.selfOnly(null)
        val deptId = numberAsLongOrNull(user?.get("deptId"))
        val roles = roleMapper.selectActiveRoleScopes(userId)
        if (roles.any { it["dataScope"] == "ALL" }) {
            return DataScopeCriteria.all()
        }
        val deptIds = mutableListOf<Long>()
        for (role in roles) {
            val roleId = numberAsLongOrNull(role["id"])
            when (role["dataScope"]?.toString()) {
                "DEPT" -> if (deptId != null) deptIds += deptId
                "DEPT_AND_CHILD" -> if (deptId != null) deptIds += deptMapper.selectDeptAndChildIds(deptId)
                "CUSTOM" -> if (roleId != null) deptIds += roleMapper.selectRoleDeptIds(roleId)
            }
        }
        return DataScopeCriteria.limited(userId, deptIds)
    }
}
