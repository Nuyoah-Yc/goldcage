package com.scaffold.framework.security

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.util.concurrent.TimeUnit

/** Redis token 白名单：登录写入，退出删除，过期自动失效；另按账号维护 token 索引，用于一次作废该账号的全部会话。 */
@Service
class TokenStore(private val redisTemplate: StringRedisTemplate) {

    fun store(token: String, username: String, expiresSeconds: Long) {
        val now = System.currentTimeMillis()
        val userKey = userKey(username)
        // 先写索引再写 token，保证有效 token 都能被 revokeAll 找到；索引分值为过期时间，写入时清理已过期的 token
        redisTemplate.opsForZSet().removeRangeByScore(userKey, 0.0, now.toDouble())
        redisTemplate.opsForZSet().add(userKey, token, (now + expiresSeconds * 1000).toDouble())
        redisTemplate.expire(userKey, expiresSeconds, TimeUnit.SECONDS)
        redisTemplate.opsForValue().set(key(token), username, expiresSeconds, TimeUnit.SECONDS)
    }

    fun usernameOf(token: String): String? = redisTemplate.opsForValue().get(key(token))

    fun revoke(token: String) {
        val username = usernameOf(token)
        redisTemplate.delete(key(token))
        if (username != null) {
            redisTemplate.opsForZSet().remove(userKey(username), token)
        }
    }

    /** 作废账号的全部 token，用于改密、重置密码、停用和删除账号。 */
    fun revokeAll(username: String) {
        val userKey = userKey(username)
        val tokens = redisTemplate.opsForZSet().range(userKey, 0, -1).orEmpty()
        redisTemplate.delete(tokens.map { key(it) } + userKey)
    }

    private fun key(token: String): String = TOKEN_KEY_PREFIX + token

    private fun userKey(username: String): String = USER_KEY_PREFIX + username

    companion object {
        private const val TOKEN_KEY_PREFIX = "auth:token:"
        private const val USER_KEY_PREFIX = "auth:user-tokens:"
    }
}
