package com.scaffold.framework.security

/**
 * 接口权限注解：当前账号不具备 [value] 权限码时返回 403。
 *
 * @property value 权限码，如 `system:user:list`
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class RequiresPermission(val value: String)
