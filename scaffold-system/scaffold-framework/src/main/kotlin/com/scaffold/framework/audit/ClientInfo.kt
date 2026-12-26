package com.scaffold.framework.audit

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * 当前请求的客户端信息，操作日志与登录日志共用。
 *
 * @property ip 客户端 IP
 * @property browser 浏览器名称与主版本，无法识别时为 null
 * @property os 操作系统，无法识别时为 null
 */
data class ClientInfo(val ip: String?, val browser: String?, val os: String?) {

    companion object {
        /** 与日志表 ip 列长度一致 */
        private const val MAX_IP_LENGTH = 64

        /** 按顺序匹配：Edge、Opera 的 User-Agent 同时含 Chrome 与 Safari，须先判断。 */
        private val BROWSERS = listOf(
            "Edge" to Regex("""Edg(?:e|A|iOS)?/(\d+)"""),
            "Opera" to Regex("""OPR/(\d+)"""),
            "Firefox" to Regex("""(?:Firefox|FxiOS)/(\d+)"""),
            "Chrome" to Regex("""(?:Chrome|CriOS)/(\d+)"""),
            "Safari" to Regex("""Version/(\d+).*Safari/"""),
        )

        /** 按顺序匹配：iOS 的 User-Agent 含 Mac OS X，Android 含 Linux，须先判断。 */
        private val SYSTEMS = listOf(
            "Windows" to "Windows",
            "iPhone" to "iOS",
            "iPad" to "iOS",
            "Android" to "Android",
            "Mac OS X" to "macOS",
            "Linux" to "Linux",
        )

        /** 当前线程没有 HTTP 请求时返回 null。 */
        fun current(): ClientInfo? = currentRequest()?.let(::of)

        fun of(request: HttpServletRequest): ClientInfo {
            val userAgent = request.getHeader("User-Agent").orEmpty()
            return ClientInfo(
                ip = ipOf(request),
                browser = BROWSERS.firstNotNullOfOrNull { (name, pattern) ->
                    pattern.find(userAgent)?.let { "$name ${it.groupValues[1].take(8)}" }
                },
                os = SYSTEMS.firstOrNull { (keyword, _) -> keyword in userAgent }?.second,
            )
        }

        /**
         * 只认反向代理覆盖写入的 X-Real-IP，没有时取连接地址；
         * X-Forwarded-For 的首段由客户端提供，可以伪造，不采用。
         */
        fun ipOf(request: HttpServletRequest): String? =
            (request.getHeader("X-Real-IP")?.trim()?.ifEmpty { null } ?: request.remoteAddr)?.take(MAX_IP_LENGTH)
    }
}

internal fun currentRequest(): HttpServletRequest? =
    (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
