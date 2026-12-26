package com.scaffold.framework.repeat

import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.common.exception.BusinessException
import com.scaffold.framework.audit.ClientInfo
import com.scaffold.framework.audit.currentRequest
import com.scaffold.framework.audit.readableArgs
import com.scaffold.framework.security.currentUsernameOrNull
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit

@Aspect
@Component
class NoRepeatSubmitAspect(
    private val redisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
) {

    @Around("@annotation(noRepeatSubmit)")
    fun guard(joinPoint: ProceedingJoinPoint, noRepeatSubmit: NoRepeatSubmit): Any? {
        val key = KEY_PREFIX + fingerprint(joinPoint)
        if (redisTemplate.opsForValue().setIfAbsent(key, "1", PROCESSING_SECONDS, TimeUnit.SECONDS) != true) {
            throw BusinessException(noRepeatSubmit.message)
        }
        val result = try {
            joinPoint.proceed()
        } catch (error: Throwable) {
            redisTemplate.delete(key)
            throw error
        }
        redisTemplate.expire(key, noRepeatSubmit.seconds, TimeUnit.SECONDS)
        return result
    }

    /** 用户（未登录时取 IP）+ 接口 + 参数的摘要；键中不留参数原文。 */
    private fun fingerprint(joinPoint: ProceedingJoinPoint): String {
        val request = currentRequest()
        val digest = MessageDigest.getInstance("SHA-256")
        val identity = currentUsernameOrNull() ?: request?.let { ClientInfo.ipOf(it) }
        digest.update("$identity|${request?.method}|${request?.requestURI}|${joinPoint.signature.toLongString()}|".toByteArray())
        digest.update(objectMapper.writeValueAsBytes(readableArgs(joinPoint.args)))
        return HexFormat.of().formatHex(digest.digest())
    }

    companion object {
        private const val KEY_PREFIX = "repeat-submit:"

        /** 处理期间的最长拦截时间；服务中途退出时到期自动放开。 */
        private const val PROCESSING_SECONDS = 120L
    }
}
