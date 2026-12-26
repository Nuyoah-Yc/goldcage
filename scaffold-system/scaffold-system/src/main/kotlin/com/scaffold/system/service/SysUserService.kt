package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.expandIds
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.pick
import com.scaffold.common.util.requireText
import com.scaffold.common.util.treeOf
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.datascope.DataScope
import com.scaffold.framework.datascope.DataScopeContext
import com.scaffold.framework.param.ParamReader
import com.scaffold.framework.security.LoginAttemptLimiter
import com.scaffold.framework.security.TokenStore
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.UserPasswordResetRequest
import com.scaffold.system.domain.dto.UserStatusRequest
import com.scaffold.system.domain.dto.UserWriteRequest
import com.scaffold.system.mapper.SysDeptMapper
import com.scaffold.system.mapper.SysPostMapper
import com.scaffold.system.mapper.SysRoleMapper
import com.scaffold.system.mapper.SysUserMapper
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 用户管理；写操作校验操作对象是否在数据权限范围内。 */
@Service
class SysUserService(
    private val mapper: SysUserMapper,
    private val roleMapper: SysRoleMapper,
    private val deptMapper: SysDeptMapper,
    private val postMapper: SysPostMapper,
    private val passwordEncoder: PasswordEncoder,
    private val permissionResolver: SystemPermissionResolver,
    private val tokenStore: TokenStore,
    private val attemptLimiter: LoginAttemptLimiter,
    private val params: ParamReader,
) {

    /** 用户页所需的引用选项，避免为只读用户申请角色、岗位和参数管理权限。 */
    fun userOptions(): Map<String, Any?> {
        val username = currentUsername()
        val canEdit = permissionResolver.hasPermission(username, "system:user:add") ||
            permissionResolver.hasPermission(username, "system:user:edit")
        val canSetPassword = permissionResolver.hasPermission(username, "system:user:add") ||
            permissionResolver.hasPermission(username, "system:user:resetPwd")
        val depts = deptMapper.selectDepts(null, null).map { it.pick("id", "parentId", "name", "status") }
        val roles = if (canEdit) {
            // 非超级管理员不能授予超级管理员角色，选项中也不提供
            val canGrantSuperAdmin = permissionResolver.isSuperAdmin(username)
            // 停用的角色、岗位随 status 一并返回，供编辑时回显用户已有的关联
            roleMapper.selectRoles(null, null, PageQuery().orderBy(SysRoleService.ROLE_ORDER), 0, EXPORT_LIMIT)
                .filter { canGrantSuperAdmin || it["code"] != SystemPermissionResolver.SUPER_ADMIN }
                .map { it.pick("id", "name", "status") }
        } else {
            emptyList()
        }
        val posts = if (canEdit) {
            postMapper.selectPosts(null, null, PageQuery().orderBy(SysPostService.POST_ORDER), 0, EXPORT_LIMIT)
                .map { mapOf("id" to it["id"], "name" to it["postName"], "status" to it["status"]) }
        } else {
            emptyList()
        }
        val initialPassword = if (canSetPassword) params.text(INIT_PASSWORD_KEY).orEmpty() else ""
        return linkedMapOf("depts" to treeOf(depts), "roles" to roles, "posts" to posts, "initPassword" to initialPassword)
    }

    @DataScope
    fun users(query: PageQuery, keyword: String?, status: Int?, deptId: Long?, postId: Long?): PageResult<Map<String, Any?>> {
        val scope = DataScopeContext.current()
        val total = mapper.countUsers(keyword, status, deptId, postId, scope)
        val rows = mapper.selectUsers(keyword, status, deptId, postId, scope, query.orderBy(USER_ORDER, USER_SORTS), query.offset(), query.normalizedPageSize())
            .map { LinkedHashMap(it).expandIds("roleIds", "postIds") }
        return PageResult.of(rows, total, query)
    }

    @DataScope
    fun exportUsers(query: PageQuery, keyword: String?, status: Int?, deptId: Long?, postId: Long?): ByteArray {
        val rows = mapper.selectUsers(
            keyword, status, deptId, postId, DataScopeContext.current(), query.orderBy(USER_ORDER, USER_SORTS), 0, EXPORT_LIMIT,
        )
        return excelOf(
            "用户",
            listOf("登录账号", "用户昵称", "手机号", "邮箱", "部门", "岗位", "角色", "状态", "创建时间", "最近登录"),
            rows.map { row ->
                listOf(
                    row["username"],
                    row["nickname"],
                    row["phone"],
                    row["email"],
                    row["deptName"],
                    row["postName"],
                    row["roleName"],
                    statusText(row["status"]),
                    row["createTime"],
                    row["lastLogin"],
                )
            },
        )
    }

    /** [encodedPassword] 供批量导入传入已加密的初始密码，不必逐行加密；缺省按请求中的密码加密。 */
    @Transactional
    fun createUser(request: UserWriteRequest, encodedPassword: String? = null): IdResponse {
        val username = requireText(request.username, "登录账号不能为空")
        val nickname = requireText(request.nickname, "用户昵称不能为空")
        if (mapper.countUsername(username, null) > 0) {
            throw BusinessException("登录账号已存在")
        }
        requireGrantableRoles(request.roleIds)
        val row = linkedMapOf<String, Any?>(
            "username" to username,
            "password" to (encodedPassword ?: passwordEncoder.encode(resolvePassword(request.password))),
            "nickname" to nickname,
            "phone" to request.phone,
            "email" to request.email,
            "deptId" to request.deptId,
            "status" to (request.status ?: 1),
        )
        mapper.insertUser(row, currentUsername())
        val userId = numberAsLong(row["id"])
        replaceUserRoles(userId, request.roleIds)
        replaceUserPosts(userId, request.postIds)
        return IdResponse(userId)
    }

    fun encodedInitPassword(): String = passwordEncoder.encode(resolvePassword(null))

    @DataScope
    @Transactional
    fun updateUser(id: Long, request: UserWriteRequest) {
        requireManageableUser(id)
        requireGrantableRoles(request.roleIds)
        request.status?.let { requireAllowedStatus(id, it) }
        if (id == BUILTIN_ADMIN_ID && request.roleIds != null &&
            roleMapper.selectRoleIdByCode(SystemPermissionResolver.SUPER_ADMIN) !in request.roleIds
        ) {
            throw BusinessException("内置管理员的超级管理员角色不允许移除")
        }
        val row = mapOf(
            "nickname" to trimToNull(request.nickname),
            "phone" to request.phone,
            "email" to request.email,
            "deptId" to request.deptId,
            "status" to request.status,
        )
        if (mapper.updateUser(id, row, currentUsername()) == 0) {
            throw BusinessException("用户不存在或已删除")
        }
        request.roleIds?.let { replaceUserRoles(id, it) }
        request.postIds?.let { replaceUserPosts(id, it) }
        if (request.status == 0) {
            revokeSessions(id)
        }
    }

    @DataScope
    @Transactional
    fun updateUserStatus(id: Long, request: UserStatusRequest) {
        val status = requireAllowedStatus(id, request.status)
        requireManageableUser(id)
        if (mapper.updateUserStatus(id, status, currentUsername()) == 0) {
            throw BusinessException("用户不存在或已删除")
        }
        if (status == 0) {
            revokeSessions(id)
        }
    }

    @DataScope
    @Transactional
    fun resetUserPassword(id: Long, request: UserPasswordResetRequest) {
        val password = resolvePassword(request.password)
        requireManageableUser(id)
        if (mapper.resetUserPassword(id, passwordEncoder.encode(password), currentUsername()) == 0) {
            throw BusinessException("用户不存在或已删除")
        }
        revokeSessions(id)
        // 忘记密码的用户多半已被锁定，重置后应能立即登录
        mapper.selectUsername(id)?.let { attemptLimiter.clear(it) }
    }

    @DataScope
    @Transactional
    fun deleteUser(id: Long) {
        if (id == BUILTIN_ADMIN_ID) {
            throw BusinessException("内置管理员不允许删除")
        }
        requireManageableUser(id)
        if (mapper.softDeleteUser(id, currentUsername()) == 0) {
            throw BusinessException("用户不存在或已删除")
        }
        revokeSessions(id)
    }

    /**
     * 用户写操作的目标校验：目标须在操作者的数据权限范围内，超级管理员账号只能由超级管理员操作。
     * 调用方法必须标注 [DataScope]，否则取到的范围是全部数据。
     */
    private fun requireManageableUser(userId: Long) {
        // 范围外的用户与不存在的用户返回同一提示，不暴露其是否存在
        if (mapper.countUserInScope(userId, DataScopeContext.current()) == 0L) {
            throw BusinessException("用户不存在或已删除")
        }
        val targetIsSuperAdmin = userId == BUILTIN_ADMIN_ID || permissionResolver.hasSuperAdminRole(userId)
        if (targetIsSuperAdmin && !permissionResolver.isSuperAdmin(currentUsername())) {
            throw BusinessException("只有超级管理员才能操作超级管理员账号")
        }
    }

    /** 状态只能为 1 正常或 0 停用，且内置管理员不允许停用；校验通过后返回该状态。 */
    private fun requireAllowedStatus(userId: Long, status: Int?): Int {
        if (status == null || (status != 0 && status != 1)) {
            throw BusinessException("用户状态只能为正常或停用")
        }
        if (userId == BUILTIN_ADMIN_ID && status == 0) {
            throw BusinessException("内置管理员不允许停用")
        }
        return status
    }

    /** 新增与重置共用：未填写时取参数配置中的初始密码，长度须为 6 到 64 位。 */
    private fun resolvePassword(value: String?): String {
        val password = trimToNull(value) ?: params.text(INIT_PASSWORD_KEY)
            ?: throw BusinessException("未填写密码，且未配置初始密码参数 $INIT_PASSWORD_KEY")
        if (password.length !in 6..64) {
            throw BusinessException("密码长度必须在6到64位之间")
        }
        return password
    }

    /** 作废用户的全部登录会话。 */
    private fun revokeSessions(userId: Long) {
        mapper.selectUsername(userId)?.let { tokenStore.revokeAll(it) }
    }

    /** 超级管理员角色只能由超级管理员授予。 */
    private fun requireGrantableRoles(roleIds: List<Long>?) {
        if (roleIds.isNullOrEmpty() || permissionResolver.isSuperAdmin(currentUsername())) {
            return
        }
        if (roleMapper.selectRoleIdByCode(SystemPermissionResolver.SUPER_ADMIN) in roleIds) {
            throw BusinessException("只有超级管理员才能授予超级管理员角色")
        }
    }

    private fun replaceUserRoles(userId: Long, roleIds: List<Long>?) {
        mapper.deleteUserRoles(userId)
        roleIds?.forEach { mapper.insertUserRole(userId, it) }
    }

    private fun replaceUserPosts(userId: Long, postIds: List<Long>?) {
        mapper.deleteUserPosts(userId)
        postIds?.forEach { mapper.insertUserPost(userId, it) }
    }

    companion object {
        private const val INIT_PASSWORD_KEY = "sys.user.initPassword"
        private const val BUILTIN_ADMIN_ID = 1L

        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        private const val USER_ORDER = "u.id"
        private val USER_SORTS = mapOf(
            "username" to "u.username", "nickname" to "u.nickname", "deptName" to "d.dept_name",
            "status" to "u.status", "createTime" to "u.create_time", "lastLogin" to "u.last_login_time",
        )
    }
}
