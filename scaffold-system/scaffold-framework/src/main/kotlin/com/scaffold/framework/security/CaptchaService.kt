package com.scaffold.framework.security

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 一次图形验证码。
 *
 * @property uuid 校验键，登录时随验证码字符一起提交
 * @property image PNG 图片的 data URL，字符本身不返回
 */
data class Captcha(val uuid: String, val image: String)

@Service
class CaptchaService(private val redisTemplate: StringRedisTemplate) {

    private val random = SecureRandom()

    fun generate(): Captcha {
        val uuid = UUID.randomUUID().toString().replace("-", "")
        val chars = CaptchaImage.CHARS
        val code = String(CharArray(CODE_LENGTH) { chars[random.nextInt(chars.length)] })
        redisTemplate.opsForValue().set(KEY_PREFIX + uuid, code, EXPIRE_SECONDS, TimeUnit.SECONDS)
        val image = Base64.getEncoder().encodeToString(CaptchaImage.png(code))
        return Captcha(uuid, "data:image/png;base64,$image")
    }

    /** 校验并立即作废验证码，大小写不敏感。 */
    fun verify(uuid: String?, code: String?): Boolean {
        if (uuid.isNullOrBlank() || code.isNullOrBlank()) return false
        val key = KEY_PREFIX + uuid
        val stored = redisTemplate.opsForValue().get(key) ?: return false
        // 并发提交同一个验证码时，只有真正删掉它的那一次有效
        return redisTemplate.delete(key) && stored.equals(code.trim(), ignoreCase = true)
    }

    companion object {
        const val KEY_PREFIX = "captcha:"
        private const val EXPIRE_SECONDS = 300L
        private const val CODE_LENGTH = 4
    }
}
