package com.scaffold.framework.security

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.TimeUnit

/**
 * 登录成功过的浏览器：登录后写入一个随机编号的 Cookie，Redis 记录它登录过哪些账号。
 * 只用来给登录失败分开计数，不能代替密码或登录状态，见 [LoginAttemptLimiter]。
 *
 * 不按 IP 区分：Docker Desktop 会把所有来访者都显示成同一个内部地址。
 */
@Service
class TrustedDevices(private val redisTemplate: StringRedisTemplate) {

    private val random = SecureRandom()

    /** Cookie 中的编号确实用 [username] 登录过时原样返回，否则为 null。 */
    fun recognize(device: String?, username: String): String? =
        device?.takeIf { ID.matches(it) && redisTemplate.opsForSet().isMember(key(it), normalized(username)) == true }

    /** 登录成功后记住这个浏览器，返回要写入 Cookie 的编号；已有的编号继续使用，一个浏览器可以登录多个账号。 */
    fun remember(device: String?, username: String): String {
        val id = device?.takeIf { ID.matches(it) && redisTemplate.hasKey(key(it)) } ?: newId()
        redisTemplate.opsForSet().add(key(id), normalized(username))
        redisTemplate.expire(key(id), LIFETIME.toDays(), TimeUnit.DAYS)
        return id
    }

    /** 只随登录请求发送，网页脚本读不到。 */
    fun cookie(device: String, secure: Boolean): ResponseCookie = ResponseCookie.from(COOKIE, device)
        .httpOnly(true).secure(secure).sameSite("Strict").path(COOKIE_PATH).maxAge(LIFETIME).build()

    private fun newId(): String = HexFormat.of().formatHex(ByteArray(16).also(random::nextBytes))

    private fun key(id: String): String = KEY_PREFIX + id

    private fun normalized(username: String): String = username.trim().lowercase()

    companion object {
        const val COOKIE = "login_device"
        private const val COOKIE_PATH = "/api/auth/login"
        private const val KEY_PREFIX = "auth:device:"
        private val LIFETIME: Duration = Duration.ofDays(180)
        private val ID = Regex("[0-9a-f]{32}")
    }
}
