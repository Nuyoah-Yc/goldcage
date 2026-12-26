package com.scaffold.system.domain.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/**
 * 登录请求。
 *
 * @property username 登录账号
 * @property password 登录密码
 * @property captcha 验证码字符；参数 sys.account.captchaEnabled 关闭时可不传
 * @property captchaUuid 验证码校验键
 */
data class LoginRequest(
    @field:NotBlank(message = "不能为空")
    @field:Size(max = 64, message = "长度不能超过64位")
    val username: String? = null,
    @field:NotBlank(message = "不能为空")
    val password: String? = null,
    val captcha: String? = null,
    val captchaUuid: String? = null,
)

/**
 * 当前用户修改密码请求。
 *
 * @property oldPassword 旧密码
 * @property newPassword 新密码，6–64 位
 */
data class ChangePasswordRequest(
    @field:NotBlank(message = "不能为空")
    val oldPassword: String? = null,
    @field:NotBlank(message = "不能为空")
    @field:Size(min = 6, max = 64, message = "长度必须在6到64位之间")
    val newPassword: String? = null,
)
