package com.scaffold.framework.security

import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Date
import java.util.UUID
import javax.crypto.SecretKey

@Service
class JwtService(
    @Value("\${scaffold.jwt.secret}") secret: String?,
    /** token 有效期（秒），同时作为 Redis 白名单过期时间 */
    @Value("\${scaffold.jwt.expires-seconds}") val expiresSeconds: Long,
) {

    private val secret: String = requireNotNull(
        secret?.takeIf { it.isNotBlank() && it.toByteArray(StandardCharsets.UTF_8).size >= MIN_SECRET_BYTES }
    ) { "JWT_SECRET 必须配置为至少 $MIN_SECRET_BYTES 字节的非空白密钥" }

    fun generateToken(userId: Long?, username: String?): String {
        val now = Instant.now()
        return Jwts.builder()
            .id(UUID.randomUUID().toString())
            .subject(username)
            .claim("userId", userId)
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(expiresSeconds)))
            .signWith(secretKey())
            .compact()
    }

    /** 解析并验签，失败（过期、篡改、格式错误）时返回 null。 */
    fun parseUsername(token: String): String? = try {
        Jwts.parser()
            .verifyWith(secretKey())
            .build()
            .parseSignedClaims(token)
            .payload
            .subject
    } catch (ex: JwtException) {
        log.debug("JWT解析失败: {}", ex.message)
        null
    } catch (ex: IllegalArgumentException) {
        log.debug("JWT解析失败: {}", ex.message)
        null
    }

    private fun secretKey(): SecretKey = Keys.hmacShaKeyFor(secret.toByteArray(StandardCharsets.UTF_8))

    companion object {
        private const val MIN_SECRET_BYTES = 32
        private val log = LoggerFactory.getLogger(JwtService::class.java)
    }
}
