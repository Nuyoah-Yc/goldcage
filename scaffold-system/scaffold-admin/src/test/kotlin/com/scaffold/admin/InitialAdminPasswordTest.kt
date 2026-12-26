package com.scaffold.admin

import com.scaffold.framework.security.LoginAttemptLimiter
import com.scaffold.framework.security.TokenStore
import com.scaffold.system.mapper.AuthMapper
import com.scaffold.system.service.InitialAdminPassword
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import java.nio.file.Files
import java.nio.file.Path

/** 首次启动生成随机管理员密码；直接构造组件，用完恢复默认密码，不影响其他测试登录。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InitialAdminPasswordTest {

    @Autowired
    private lateinit var authMapper: AuthMapper

    @Autowired
    private lateinit var passwordEncoder: PasswordEncoder

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var tokenStore: TokenStore

    @Autowired
    private lateinit var attemptLimiter: LoginAttemptLimiter

    @TempDir
    private lateinit var directory: Path

    private lateinit var original: String

    private fun hash(): String = jdbcTemplate.queryForObject("SELECT password FROM sys_user WHERE username = 'admin'", String::class.java)!!

    @BeforeEach
    fun remember() {
        original = hash()
    }

    @AfterEach
    fun restore() {
        jdbcTemplate.update("UPDATE sys_user SET password = ? WHERE username = 'admin'", original)
        jdbcTemplate.update("UPDATE sys_config SET config_value = 'Yy@123456' WHERE config_key = 'sys.user.initPassword'")
        attemptLimiter.clear("admin")
    }

    private fun component(file: String) = InitialAdminPassword(authMapper, passwordEncoder, tokenStore, attemptLimiter, file)

    private fun run(file: String) = component(file).run(null)

    @Test
    fun replacesTheDefaultPasswordOnceAndForgetsItAfterAChange() {
        val file = directory.resolve("nested/initial-admin-password")
        run(file.toString())

        val generated = Files.readString(file).trim()
        assertThat(generated).hasSize(16)
        assertThat(passwordEncoder.matches(generated, hash())).isTrue()
        assertThat(passwordEncoder.matches("admin123", hash())).isFalse()

        // 再次启动不会换密码
        run(file.toString())
        assertThat(Files.readString(file).trim()).isEqualTo(generated)
        assertThat(passwordEncoder.matches(generated, hash())).isTrue()

        // 管理员自己改过密码后，保存的初始密码已无用
        jdbcTemplate.update("UPDATE sys_user SET password = ? WHERE username = 'admin'", passwordEncoder.encode("changed-by-admin"))
        run(file.toString())
        assertThat(file).doesNotExist()
        assertThat(passwordEncoder.matches("changed-by-admin", hash())).isTrue()
    }

    @Test
    fun forgottenPasswordIsReplacedOnRequest() {
        val file = directory.resolve("initial-admin-password")
        jdbcTemplate.update("UPDATE sys_user SET password = ? WHERE username = 'admin'", passwordEncoder.encode("forgotten"))
        repeat(5) { attemptLimiter.reserveAttempt("admin", 5, 10) }
        tokenStore.store("old-token", "admin", 60)
        val request = Files.createFile(directory.resolve(InitialAdminPassword.RESET_FILE))

        run(file.toString())

        assertThat(passwordEncoder.matches(Files.readString(file).trim(), hash())).isTrue()
        assertThat(request).doesNotExist()
        assertThat(attemptLimiter.lockedMinutes("admin", 5)).isNull()
        assertThat(tokenStore.usernameOf("old-token")).isNull()

        // 改过密码后，保存的密码立即删除；别人改密码不影响
        component(file.toString()).forget("chensy")
        assertThat(file).exists()
        component(file.toString()).forget("Admin")
        assertThat(file).doesNotExist()
    }

    @Test
    fun publicInitPasswordIsReplacedAndDemoAccountsAreKept() {
        run(directory.resolve("initial-admin-password").toString())
        assertThat(initPassword()).hasSize(16)
        assertThat(statusOf("chensy")).isEqualTo(1)
        assertThat(statusOf("wumin")).isEqualTo(1)

        // 改过的初始密码不再动
        jdbcTemplate.update("UPDATE sys_config SET config_value = 'Team@2026' WHERE config_key = 'sys.user.initPassword'")
        run(directory.resolve("initial-admin-password").toString())
        assertThat(initPassword()).isEqualTo("Team@2026")
        jdbcTemplate.update("UPDATE sys_config SET config_value = 'Yy@123456' WHERE config_key = 'sys.user.initPassword'")
    }

    @Test
    fun doesNothingUnlessConfigured() {
        run("")
        assertThat(hash()).isEqualTo(original)
        assertThat(statusOf("chensy")).isEqualTo(1)
        assertThat(initPassword()).isEqualTo("Yy@123456")
    }

    private fun statusOf(username: String): Int = jdbcTemplate.queryForObject("SELECT status FROM sys_user WHERE username = ?", Int::class.java, username)!!

    private fun initPassword(): String =
        jdbcTemplate.queryForObject("SELECT config_value FROM sys_config WHERE config_key = 'sys.user.initPassword'", String::class.java)!!
}
