package com.scaffold.framework.security

import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

/** 当前登录账号；未登录（含免登录接口）时为 null。 */
fun currentUsernameOrNull(): String? = SecurityContextHolder.getContext().authentication
    ?.takeUnless { it is AnonymousAuthenticationToken }
    ?.principal?.toString()

/** 写入 create_by / update_by 的账号；定时任务、免登录接口等没有登录账号的场景记为 system。 */
fun currentUsername(): String = currentUsernameOrNull() ?: "system"
