package com.scaffold.system.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.framework.audit.ClientInfo
import com.scaffold.framework.param.ParamReader
import com.scaffold.framework.security.CaptchaService
import com.scaffold.framework.security.JwtService
import com.scaffold.framework.security.LoginAttemptLimiter
import com.scaffold.framework.security.TokenStore
import com.scaffold.framework.security.TrustedDevices
import com.scaffold.framework.security.currentUsernameOrNull
import com.scaffold.system.domain.AuthUserRow
import com.scaffold.system.domain.MenuRow
import com.scaffold.system.domain.dto.ChangePasswordRequest
import com.scaffold.system.domain.dto.LoginRequest
import com.scaffold.system.domain.vo.CaptchaResponse
import com.scaffold.system.domain.vo.CurrentUserResponse
import com.scaffold.system.domain.vo.LoginResponse
import com.scaffold.system.domain.vo.RouteVO
import com.scaffold.system.mapper.AuthMapper
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service

/** 登录结果；[device] 要写回浏览器的 Cookie，不放在响应内容里。 */
class LoginResult(val response: LoginResponse, val device: String)

@Service
class AuthService(
    private val authMapper: AuthMapper,
    private val passwordEncoder: PasswordEncoder,
    private val jwtService: JwtService,
    private val tokenStore: TokenStore,
    private val captchaService: CaptchaService,
    private val attemptLimiter: LoginAttemptLimiter,
    private val trustedDevices: TrustedDevices,
    private val params: ParamReader,
    private val initialAdminPassword: InitialAdminPassword,
) {

    private val absentUserHash: String by lazy { passwordEncoder.encode("absent-user") }

    /** 参数 sys.account.captchaEnabled 关闭后不生成验证码，登录也不再校验。 */
    fun captcha(): CaptchaResponse {
        if (!captchaEnabled()) return CaptchaResponse(enabled = false)
        val captcha = captchaService.generate()
        return CaptchaResponse(enabled = true, uuid = captcha.uuid, image = captcha.image)
    }

    /** [device] 为浏览器 Cookie 中的编号，见 [TrustedDevices]。 */
    fun login(request: LoginRequest, device: String?): LoginResult {
        if (captchaEnabled() && !captchaService.verify(request.captchaUuid, request.captcha)) {
            throw BusinessException("验证码错误或已过期")
        }
        val account = checkNotNull(request.username) { "登录账号由请求校验保证非空" }.trim()
        val maxFailures = params.int(MAX_FAILURES_KEY, DEFAULT_MAX_FAILURES)
        val knownDevice = trustedDevices.recognize(device, account)
        val remaining = if (maxFailures > 0) reserveAttempt(account, maxFailures, knownDevice) else null
        val user = authMapper.selectUserByUsername(account)
        // 账号不存在时也做一次同等耗时的比对，避免从响应时间判断账号是否存在
        val matched = passwordEncoder.matches(request.password, user?.password ?: absentUserHash)
        if (user == null || !matched) {
            recordLoginLog(account, LOGIN, 0, "账号或密码错误")
            throw BusinessException(failureMessage(remaining))
        }
        if (user.status != 1) {
            attemptLimiter.succeed(account, knownDevice)
            recordLoginLog(account, LOGIN, 0, "账号已停用")
            throw BusinessException("账号已停用")
        }
        attemptLimiter.succeed(account, knownDevice)
        val username = checkNotNull(user.username) { "sys_user.username 不应为空" }
        val token = jwtService.generateToken(user.id, username)
        tokenStore.store(token, username, jwtService.expiresSeconds)
        recordLoginLog(username, LOGIN, 1, "登录成功")
        authMapper.updateLastLoginTime(user.id)
        return LoginResult(LoginResponse(token, jwtService.expiresSeconds), trustedDevices.remember(device, username))
    }

    fun logout() {
        val authentication = SecurityContextHolder.getContext().authentication
        val token = authentication?.credentials as? String
        if (token != null) {
            tokenStore.revoke(token)
            recordLoginLog(authentication.principal?.toString(), LOGOUT, 1, "退出登录")
        }
        SecurityContextHolder.clearContext()
    }

    fun currentUser(): CurrentUserResponse {
        val user = currentUserRow()
        val roleCodes = authMapper.selectRoleCodes(user.id)
        return CurrentUserResponse(
            userId = user.id,
            username = user.username,
            nickname = user.nickname,
            deptId = user.deptId,
            deptName = user.deptName,
            roles = roleCodes,
            permissions = if (SUPER_ADMIN in roleCodes) authMapper.selectAllPermissions() else authMapper.selectPermissions(user.id),
            defaultTheme = params.text(THEME_KEY)?.lowercase()?.takeIf { it in THEMES } ?: THEMES.first(),
        )
    }

    fun routes(): Map<String, Any> {
        val user = currentUserRow()
        // 超级管理员不受角色菜单分配限制，新增菜单无需再授权即可见
        val menus = if (SUPER_ADMIN in authMapper.selectRoleCodes(user.id)) {
            authMapper.selectAllRouteMenus()
        } else {
            authMapper.selectRouteMenus(user.id)
        }
        return mapOf("routes" to buildRoutes(menus))
    }

    fun changePassword(request: ChangePasswordRequest) {
        val user = currentUserRow()
        if (!passwordEncoder.matches(request.oldPassword, user.password)) {
            throw BusinessException("旧密码不正确")
        }
        if (passwordEncoder.matches(request.newPassword, user.password)) {
            throw BusinessException("新密码不能与旧密码一致")
        }
        if (request.newPassword == InitialAdminPassword.DEFAULT_PASSWORD) {
            throw BusinessException("这是公开的默认密码，请换一个")
        }
        requireEncodable(checkNotNull(request.newPassword) { "新密码由请求校验保证非空" })
        val updated = authMapper.updatePassword(user.id, user.username, passwordEncoder.encode(request.newPassword))
        if (updated == 0) {
            throw BusinessException("密码修改失败")
        }
        // 旧密码签发的会话全部作废（含当前会话），需用新密码重新登录
        user.username?.let { tokenStore.revokeAll(it) }
        initialAdminPassword.forget(user.username)
    }

    private fun captchaEnabled(): Boolean = params.boolean(CAPTCHA_ENABLED_KEY, true)

    private fun lockMinutes(): Int = params.int(LOCK_MINUTES_KEY, DEFAULT_LOCK_MINUTES).coerceAtLeast(1)

    /** 占用一次登录机会，返回失败后还能试几次；已锁定时直接拒绝，不再比对密码。 */
    private fun reserveAttempt(account: String, maxFailures: Int, device: String?): Int {
        val lockedMinutes = attemptLimiter.lockedMinutes(account, maxFailures, device)
        val remaining = if (lockedMinutes == null) attemptLimiter.reserveAttempt(account, maxFailures, lockMinutes(), device) else -1
        if (remaining < 0) {
            recordLoginLog(account, LOGIN, 0, "账号已锁定")
            throw BusinessException("登录失败次数过多，账号已锁定，请 ${lockedMinutes ?: lockMinutes()} 分钟后再试")
        }
        return remaining
    }

    /** 说明还能试几次，用完则提示锁定时长；[remaining] 为 null 表示没有启用锁定。 */
    private fun failureMessage(remaining: Int?): String = when {
        remaining == null -> "账号或密码错误"
        remaining > 0 -> "账号或密码错误，还可尝试 $remaining 次"
        else -> "登录失败次数过多，账号已锁定，请 ${lockMinutes()} 分钟后再试"
    }

    private fun recordLoginLog(username: String?, eventType: String, status: Int, msg: String) {
        authMapper.insertLoginLog(username, eventType, ClientInfo.current(), status, msg)
    }

    private fun currentUserRow(): AuthUserRow {
        val user = currentUsernameOrNull()?.let { authMapper.selectUserByUsername(it) }
        if (user == null || user.status != 1) {
            throw BusinessException(401, "未认证或登录已过期")
        }
        return user
    }

    private fun buildRoutes(menus: List<MenuRow>): List<RouteVO> {
        val byId = LinkedHashMap<Long?, RouteVO>()
        menus.sortedWith(compareBy<MenuRow>({ it.parentId }, { it.sort }, { it.id }))
            .forEach { byId[it.id] = toRoute(it) }
        val roots = mutableListOf<RouteVO>()
        for (route in byId.values) {
            val parent = byId[route.parentId]
            if (parent == null) {
                roots += route
            } else {
                parent.children += route
            }
        }
        return roots
    }

    private fun toRoute(menu: MenuRow): RouteVO = RouteVO(
        id = menu.id,
        parentId = menu.parentId,
        name = menu.menuName,
        path = menu.path,
        component = menu.component,
        icon = menu.icon,
        permission = menu.permission,
        visible = menu.visible != 0,
    )

    companion object {
        private const val SUPER_ADMIN = "super_admin"
        private const val LOGIN = "LOGIN"
        private const val LOGOUT = "LOGOUT"
        private const val CAPTCHA_ENABLED_KEY = "sys.account.captchaEnabled"
        private const val MAX_FAILURES_KEY = "sys.login.maxFailures"
        private const val LOCK_MINUTES_KEY = "sys.login.lockMinutes"
        private const val THEME_KEY = "sys.index.appearance"
        private const val DEFAULT_MAX_FAILURES = 5
        private const val DEFAULT_LOCK_MINUTES = 10
        private val THEMES = listOf("light", "dark", "auto")
    }
}
