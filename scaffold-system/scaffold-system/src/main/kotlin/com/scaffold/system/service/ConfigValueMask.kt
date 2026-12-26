package com.scaffold.system.service

/**
 * 参数值打码：键名含密码、密钥、令牌类词语的参数不输出原文。
 * 识别规则与前端 `utils/configValue.ts` 的 `inferConfigKind` 一致，修改时两处同步。
 */
object ConfigValueMask {
    private const val MASK = "••••••"
    private val SECRET_KEY = Regex(
        "password|passwd|secret|token|apikey|api_key|accesskey|privatekey|pwd",
        RegexOption.IGNORE_CASE,
    )
    private val SWITCH_VALUE = Regex("true|false", RegexOption.IGNORE_CASE)

    /** 密钥类参数返回固定掩码，其余原样返回；值为 true / false 的是开关，不算密钥。 */
    fun display(key: String, value: String): String =
        if (SECRET_KEY.containsMatchIn(key) && !SWITCH_VALUE.matches(value.trim())) MASK else value
}
