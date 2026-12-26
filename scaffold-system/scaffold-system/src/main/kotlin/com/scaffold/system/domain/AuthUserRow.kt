package com.scaffold.system.domain

/**
 * 登录认证查询行：sys_user 关联 sys_dept，由 MyBatis 按驼峰自动映射。
 *
 * @property id 用户 ID
 * @property username 登录账号
 * @property password BCrypt 密码摘要
 * @property nickname 用户昵称
 * @property status 账号状态：1 正常，0 停用
 * @property deptId 所属部门 ID
 * @property deptName 所属部门名称
 */
class AuthUserRow {
    var id: Long? = null
    var username: String? = null
    var password: String? = null
    var nickname: String? = null
    var status: Int? = null
    var deptId: Long? = null
    var deptName: String? = null
}
