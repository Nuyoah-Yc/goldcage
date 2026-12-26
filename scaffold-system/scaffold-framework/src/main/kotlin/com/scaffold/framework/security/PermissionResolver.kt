package com.scaffold.framework.security

/** 按账号判断权限码的扩展点，由业务模块提供实现。 */
fun interface PermissionResolver {

    fun hasPermission(username: String, permission: String): Boolean
}
