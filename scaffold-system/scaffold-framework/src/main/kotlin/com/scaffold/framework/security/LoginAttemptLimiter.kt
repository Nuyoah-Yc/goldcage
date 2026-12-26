package com.scaffold.framework.security

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.util.concurrent.TimeUnit

/**
 * 登录失败计数：同一账号连续失败达到上限后锁定一段时间，登录成功或重置密码后清零。
 * 不存在的账号同样计数，提示与真实账号一致，不暴露账号是否存在。
 */
@Service
class LoginAttemptLimiter(private val redisTemplate: StringRedisTemplate) {

    /** 剩余锁定分钟数（不足一分钟按一分钟算）；未锁定时为 null。 */
    fun lockedMinutes(username: String, maxFailures: Int): Long? {
        val key = key(username)
        val failures = redisTemplate.opsForValue().get(key)?.toIntOrNull() ?: return null
        if (failures < maxFailures) return null
        val seconds = redisTemplate.getExpire(key, TimeUnit.SECONDS)
        return if (seconds > 0) (seconds + 59) / 60 else null
    }

    /**
     * 比对密码之前先占用一次机会并重新计时，返回之后还剩的次数；负数表示机会已用完，这次不能再比对。
     * 先占用再比对，同时提交的多个请求才会各算一次；登录成功后由 [clear] 清零。
     */
    fun reserveAttempt(username: String, maxFailures: Int, lockMinutes: Int): Int {
        val key = key(username)
        val failures = redisTemplate.opsForValue().increment(key) ?: 1L
        redisTemplate.expire(key, lockMinutes.toLong(), TimeUnit.MINUTES)
        return (maxFailures - failures).coerceAtLeast(-1).toInt()
    }

    fun clear(username: String) {
        redisTemplate.delete(key(username))
    }

    private fun key(username: String): String = KEY_PREFIX + username.trim().lowercase()

    companion object {
        private const val KEY_PREFIX = "auth:login-failures:"
    }
}
