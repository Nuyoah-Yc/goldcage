package com.scaffold.system.service

import com.scaffold.framework.security.LoginAttemptLimiter
import com.scaffold.framework.security.TokenStore
import com.scaffold.system.mapper.AuthMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom

/**
 * 启动时处理初始化脚本里公开的密码，只在配置了 `scaffold.security.initial-admin-password-file` 时生效：
 *
 * - 内置管理员仍是默认密码时，换成随机密码并写入该文件供安装者查看；管理员自己改过密码后删除文件。
 * - 同目录下有 [RESET_FILE] 时，为忘记密码的管理员重新生成密码，并解除登录锁定、作废原来的登录。
 *   能在这个目录里建文件的人本来就能控制这台服务器，所以不需要旧密码。
 * - 新建用户的初始密码仍是公开的默认值时换成随机值。
 */
@Component
class InitialAdminPassword(
    private val authMapper: AuthMapper,
    private val passwordEncoder: PasswordEncoder,
    private val tokenStore: TokenStore,
    private val attemptLimiter: LoginAttemptLimiter,
    @Value("\${scaffold.security.initial-admin-password-file:}") private val file: String,
) : ApplicationRunner {

    private val path: Path? = file.trim().takeIf { it.isNotEmpty() }?.let(Path::of)

    override fun run(args: ApplicationArguments?) {
        val path = path ?: return
        val request = path.resolveSibling(RESET_FILE)
        val admin = authMapper.selectUserByUsername(ADMIN)
        if (admin != null) {
            if (Files.exists(request) || passwordEncoder.matches(DEFAULT_PASSWORD, admin.password)) {
                val password = randomPassword()
                // 先写文件再改库：中途失败时仍可用原来的密码登录，不会出现谁也不知道的密码
                path.parent?.let(Files::createDirectories)
                Files.writeString(path, password + "\n")
                authMapper.updatePassword(admin.id, admin.username, passwordEncoder.encode(password))
                tokenStore.revokeAll(admin.username ?: ADMIN)
                attemptLimiter.clear(ADMIN)
                Files.deleteIfExists(request)
                log.info("已为管理员 {} 生成新密码，保存在 {}", ADMIN, path)
            } else if (Files.exists(path) && !passwordEncoder.matches(Files.readString(path).trim(), admin.password)) {
                Files.delete(path)
            }
        }
        if (authMapper.replaceConfigValue(INIT_PASSWORD_KEY, PUBLIC_INIT_PASSWORD, randomPassword()) > 0) {
            log.info("新建用户的初始密码原为公开的默认值，已换成随机值，可在参数配置中查看和修改")
        }
    }

    /** 管理员改过密码后，保存的初始密码已经无用，立即删除，启动脚本不会再显示它。 */
    fun forget(username: String?) {
        if (!username.equals(ADMIN, ignoreCase = true)) return
        path?.let { runCatching { Files.deleteIfExists(it) } }
    }

    private fun randomPassword(): String {
        val random = SecureRandom()
        return String(CharArray(16) { ALPHABET[random.nextInt(ALPHABET.length)] })
    }

    companion object {
        const val DEFAULT_PASSWORD = "admin123"

        /** 放在初始密码文件旁边的空文件，表示要重置管理员密码。 */
        const val RESET_FILE = "reset-admin-password"
        private const val ADMIN = "admin"
        private const val INIT_PASSWORD_KEY = "sys.user.initPassword"
        private const val PUBLIC_INIT_PASSWORD = "Yy@123456"

        /** 去掉容易看错的字符。 */
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        private val log = LoggerFactory.getLogger(InitialAdminPassword::class.java)
    }
}
