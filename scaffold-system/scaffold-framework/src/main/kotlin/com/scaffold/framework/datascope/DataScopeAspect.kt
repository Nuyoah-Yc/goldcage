package com.scaffold.framework.datascope

import com.scaffold.framework.security.currentUsernameOrNull
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.stereotype.Component

@Aspect
@Component
class DataScopeAspect(private val dataScopeResolver: DataScopeResolver) {

    @Around("@annotation(com.scaffold.framework.datascope.DataScope) || @within(com.scaffold.framework.datascope.DataScope)")
    fun applyDataScope(joinPoint: ProceedingJoinPoint): Any? {
        DataScopeContext.set(dataScopeResolver.resolve(currentUsernameOrNull()))
        try {
            return joinPoint.proceed()
        } finally {
            DataScopeContext.clear()
        }
    }
}
