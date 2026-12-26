package com.scaffold.framework.security

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.util.concurrent.TimeUnit

/**
 * 登录失败计数：同一账号连续失败达到上限后锁定一段时间，登录成功或重置密码后清零。
 * 不存在的账号同样计数，提示与真实账号一致，不暴露账号是否存在。
 *
 * 用这个账号登录过的浏览器（见 [TrustedDevices]）各自单独计数，其余的合在一起计数：
 * 别人故意输错密码，锁不住本人常用的浏览器。
 */
@Service
class LoginAttemptLimiter(private val redisTemplate: StringRedisTemplate) {

    /** 剩余锁定分钟数（不足一分钟按一分钟算）；未锁定时为 null。[device] 为空表示没有登录过这个账号的浏览器。 */
    fun lockedMinutes(username: String, maxFailures: Int, device: String? = null): Long? {
        val key = key(username, device)
        val failures = redisTemplate.opsForValue().get(key)?.toIntOrNull() ?: return null
        if (failures < maxFailures) return null
        val seconds = redisTemplate.getExpire(key, TimeUnit.SECONDS)
        return if (seconds > 0) (seconds + 59) / 60 else null
    }

    /**
     * 比对密码之前先占用一次机会并重新计时，返回之后还剩的次数；负数表示机会已用完，这次不能再比对。
     * 先占用再比对，同时提交的多个请求才会各算一次；登录成功后由 [succeed] 清零。
     */
    fun reserveAttempt(username: String, maxFailures: Int, lockMinutes: Int, device: String? = null): Int {
        val key = key(username, device)
        if (device != null) {
            // 记下有计数的浏览器，管理员重置密码时才能一并解除
            val devices = devicesKey(username)
            redisTemplate.opsForSet().add(devices, device)
            redisTemplate.expire(devices, lockMinutes.toLong(), TimeUnit.MINUTES)
        }
        val failures = redisTemplate.opsForValue().increment(key) ?: 1L
        redisTemplate.expire(key, lockMinutes.toLong(), TimeUnit.MINUTES)
        return (maxFailures - failures).coerceAtLeast(-1).toInt()
    }

    /** 密码正确，清零这个浏览器所在的计数；其他浏览器的失败次数保留，否则本人每次登录都会让猜密码的人重新获得机会。 */
    fun succeed(username: String, device: String? = null) {
        redisTemplate.delete(key(username, device))
    }

    /** 解除账号的全部锁定，用于重置密码。 */
    fun clear(username: String) {
        val devices = devicesKey(username)
        val keys = redisTemplate.opsForSet().members(devices).orEmpty().map { key(username, it) }
        redisTemplate.delete(keys + key(username, null) + devices)
    }

    private fun key(username: String, device: String?): String =
        KEY_PREFIX + normalized(username) + if (device == null) "" else "$DEVICE_MARK$device"

    private fun devicesKey(username: String): String = DEVICES_PREFIX + normalized(username)

    private fun normalized(username: String): String = username.trim().lowercase()

    companion object {
        private const val KEY_PREFIX = "auth:login-failures:"
        private const val DEVICES_PREFIX = "auth:login-failure-devices:"

        /** 编号是随机的，别人猜不到，所以无法用拼出来的账号去占用某个浏览器的计数。 */
        private const val DEVICE_MARK = "\n"
    }
}
