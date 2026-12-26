package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.imageio.ImageIO

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginProtectionApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun captchaIsAnImageAndCodeIsNotReturned() {
        val captcha = captcha()

        assertThat(captcha).containsOnlyKeys("enabled", "uuid", "image").containsEntry("enabled", true)
        val image = captcha["image"].toString()
        assertThat(image).startsWith("data:image/png;base64,").doesNotContain(CaptchaCodes.of(captcha["uuid"]))
        val picture = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(image.substringAfter(","))))
        assertThat(picture.width).isEqualTo(240)
        assertThat(picture.height).isEqualTo(80)
    }

    @Test
    fun captchaCanOnlyBeUsedOnce() {
        val uuid = captcha()["uuid"]
        val code = CaptchaCodes.of(uuid)

        assertThat(submit("admin", "admin123", uuid, "0000").body).containsEntry("message", "验证码错误或已过期")
        assertThat(submit("admin", "admin123", uuid, code).body).containsEntry("message", "验证码错误或已过期")
        assertThat(submit("admin", "admin123", null, null).body).containsEntry("message", "验证码错误或已过期")
    }

    @Test
    fun captchaCanBeSwitchedOffByParameter() {
        withParam("sys.account.captchaEnabled", "false") {
            assertThat(captcha()["enabled"]).isEqualTo(false)
            assertThat(captcha()["image"]).isNull()
            assertThat(submit("admin", "admin123", null, null).statusCode).isEqualTo(HttpStatus.OK)
        }
        assertThat(submit("admin", "admin123", null, null).statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
    }

    @Test
    fun accountIsLockedAfterRepeatedFailuresAndUnlockedByPasswordReset() {
        val headers = adminHeaders()
        val username = "lock_${System.nanoTime()}"
        val id = idOf(
            restTemplate.exchangeJson(
                "/api/system/users", HttpMethod.POST,
                mapOf("username" to username, "nickname" to "锁定测试", "password" to "right-password"), headers,
            ).body
        )
        try {
            withParam("sys.login.maxFailures", "3") {
                assertThat(messageOf(username, "wrong")).isEqualTo("账号或密码错误，还可尝试 2 次")
                // 大小写不同仍是同一个账号
                assertThat(messageOf(username.uppercase(), "wrong")).isEqualTo("账号或密码错误，还可尝试 1 次")
                assertThat(messageOf(username, "wrong")).isEqualTo("登录失败次数过多，账号已锁定，请 10 分钟后再试")
                // 锁定期间密码正确也不能登录
                assertThat(messageOf(username, "right-password")).isEqualTo("登录失败次数过多，账号已锁定，请 10 分钟后再试")
                assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_login_log WHERE username = ? AND msg = '账号已锁定'", Int::class.java, username))
                    .isEqualTo(1)

                restTemplate.exchangeJson("/api/system/users/$id/password", HttpMethod.PUT, mapOf("password" to "new-password"), headers)
                assertThat(TestAuthClient.login(restTemplate, username, "new-password")).isNotBlank()
            }
        } finally {
            restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, headers)
        }
    }

    @Test
    fun successfulLoginClearsFailuresAndUnknownAccountLooksTheSame() {
        withParam("sys.login.maxFailures", "3") {
            messageOf("admin", "wrong")
            messageOf("admin", "wrong")
            TestAuthClient.login(restTemplate, "admin", "admin123")
            assertThat(messageOf("admin", "wrong")).isEqualTo("账号或密码错误，还可尝试 2 次")
            TestAuthClient.login(restTemplate, "admin", "admin123")

            val absent = "absent_${System.nanoTime()}"
            assertThat(messageOf(absent, "wrong")).isEqualTo("账号或密码错误，还可尝试 2 次")
            messageOf(absent, "wrong")
            assertThat(messageOf(absent, "wrong")).isEqualTo("登录失败次数过多，账号已锁定，请 10 分钟后再试")
        }
    }

    @Test
    fun zeroDisablesLocking() {
        withParam("sys.login.maxFailures", "0") {
            val username = "never_${System.nanoTime()}"
            repeat(7) { assertThat(messageOf(username, "wrong")).isEqualTo("账号或密码错误") }
        }
    }

    @Test
    fun currentUserCarriesDefaultTheme() {
        val headers = adminHeaders()
        assertThat(dataOf(restTemplate.getJson("/api/auth/me", headers).body)).containsEntry("defaultTheme", "light")
        withParam("sys.index.appearance", "dark") {
            assertThat(dataOf(restTemplate.getJson("/api/auth/me", headers).body)).containsEntry("defaultTheme", "dark")
        }
        withParam("sys.index.appearance", "<unknown>") {
            assertThat(dataOf(restTemplate.getJson("/api/auth/me", headers).body)).containsEntry("defaultTheme", "light")
        }
    }

    @Test
    fun builtinParameterOnlyAllowsValueAndRemarkChanges() {
        val headers = adminHeaders()
        val key = "sys.account.captchaEnabled"
        val id = jdbcTemplate.queryForObject("SELECT id FROM sys_config WHERE config_key = ?", Long::class.java, key)
        val before = jdbcTemplate.queryForMap("SELECT config_name, config_type, builtin FROM sys_config WHERE id = ?", id)
        try {
            val update = restTemplate.exchangeJson(
                "/api/system/configs/$id", HttpMethod.PUT,
                mapOf("name" to "改名", "value" to "false", "type" to "N", "builtin" to false), headers,
            )
            assertThat(update.statusCode).isEqualTo(HttpStatus.OK)
            assertThat(captcha()["enabled"]).isEqualTo(false)
            assertThat(jdbcTemplate.queryForMap("SELECT config_name, config_type, builtin FROM sys_config WHERE id = ?", id)).isEqualTo(before)
            assertThat(restTemplate.exchangeJson("/api/system/configs/$id", HttpMethod.DELETE, null, headers).statusCode)
                .isEqualTo(HttpStatus.BAD_REQUEST)
        } finally {
            jdbcTemplate.update("UPDATE sys_config SET config_value = 'true' WHERE id = ?", id)
        }
    }

    private fun captcha(): JsonMap = dataOf(restTemplate.exchange("/api/auth/captcha", HttpMethod.GET, HttpEntity.EMPTY, MAP_TYPE).body)

    private fun submit(username: String, password: String, uuid: Any?, code: String?): ResponseEntity<JsonMap> = restTemplate.exchange(
        "/api/auth/login", HttpMethod.POST,
        HttpEntity(mapOf("username" to username, "password" to password, "captcha" to code, "captchaUuid" to uuid)), MAP_TYPE,
    )

    private fun messageOf(username: String, password: String): Any? =
        TestAuthClient.loginResponse(restTemplate, username, password).body!!["message"]

    private fun adminHeaders() = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))

    /** 临时修改参数，结束后还原。 */
    private fun withParam(key: String, value: String, block: () -> Unit) {
        val previous = jdbcTemplate.queryForObject("SELECT config_value FROM sys_config WHERE config_key = ?", String::class.java, key)
        jdbcTemplate.update("UPDATE sys_config SET config_value = ? WHERE config_key = ?", value, key)
        try {
            block()
        } finally {
            jdbcTemplate.update("UPDATE sys_config SET config_value = ? WHERE config_key = ?", previous, key)
        }
    }
}
