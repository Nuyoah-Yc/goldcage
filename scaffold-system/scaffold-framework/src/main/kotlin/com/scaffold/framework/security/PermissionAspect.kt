package com.scaffold.framework.security

import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Component

@Aspect
@Component
class PermissionAspect(private val permissionResolver: PermissionResolver) {

    @Around("@annotation(requiresPermission)")
    fun checkPermission(joinPoint: ProceedingJoinPoint, requiresPermission: RequiresPermission): Any? {
        val username = currentUsernameOrNull()
        if (username == null || !permissionResolver.hasPermission(username, requiresPermission.value)) {
            throw AccessDeniedException("没有访问权限")
        }
        return joinPoint.proceed()
    }
}
