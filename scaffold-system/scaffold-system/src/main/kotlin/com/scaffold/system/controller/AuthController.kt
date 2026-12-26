package com.scaffold.system.controller

import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.security.TrustedDevices
import com.scaffold.system.domain.dto.ChangePasswordRequest
import com.scaffold.system.domain.dto.LoginRequest
import com.scaffold.system.domain.vo.CaptchaResponse
import com.scaffold.system.domain.vo.CurrentUserResponse
import com.scaffold.system.domain.vo.LoginResponse
import com.scaffold.system.service.AuthService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/auth")
class AuthController(private val authService: AuthService, private val trustedDevices: TrustedDevices) {

    @GetMapping("/captcha")
    fun captcha(): R<CaptchaResponse> = R.success(authService.captcha())

    @PostMapping("/login")
    fun login(
        @Valid @RequestBody request: LoginRequest,
        @CookieValue(TrustedDevices.COOKIE, required = false) device: String?,
        http: HttpServletRequest,
        response: HttpServletResponse,
    ): R<LoginResponse> {
        val result = authService.login(request, device)
        val secure = http.isSecure || http.getHeader("X-Forwarded-Proto").equals("https", ignoreCase = true)
        response.addHeader(HttpHeaders.SET_COOKIE, trustedDevices.cookie(result.device, secure).toString())
        return R.success(result.response)
    }

    @PostMapping("/logout")
    fun logout(): R<Unit> {
        authService.logout()
        return R.ok()
    }

    @GetMapping("/me")
    fun me(): R<CurrentUserResponse> = R.success(authService.currentUser())

    @GetMapping("/routes")
    fun routes(): R<Map<String, Any>> = R.success(authService.routes())

    @PutMapping("/password")
    @OperLog(module = "账号安全", action = "修改密码")
    fun changePassword(@Valid @RequestBody request: ChangePasswordRequest): R<Unit> {
        authService.changePassword(request)
        return R.ok()
    }
}
