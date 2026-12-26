package com.scaffold.admin

import com.scaffold.framework.security.TrustedDevices
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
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

    /** 别人故意输错密码，只锁住没有登录过这个账号的浏览器；本人常用的浏览器单独计数。 */
    @Test
    fun othersCannotLockOutABrowserThatHasLoggedInBefore() {
        val username = newUser("known", "right-password")
        withParam("sys.login.maxFailures", "3") {
            val device = deviceOf(submit(username, "right-password", null))
            repeat(3) { submit(username, "guess", null) }
            assertThat(submit(username, "right-password", null).body!!["message"].toString()).contains("账号已锁定")

            assertThat(submit(username, "wrong", device).body).containsEntry("message", "账号或密码错误，还可尝试 2 次")
            val login = submit(username.uppercase(), "right-password", device)
            assertThat(login.statusCode).isEqualTo(HttpStatus.OK)
            assertThat(deviceOf(login)).describedAs("继续使用原来的编号").isEqualTo(device)
            // 本人登录成功，不会让猜密码的人重新获得机会
            assertThat(submit(username, "guess", null).body!!["message"].toString()).contains("账号已锁定")

            // 编号被偷走也只有同样多的机会，重置密码一并解除
            repeat(3) { submit(username, "guess", device) }
            assertThat(submit(username, "right-password", device).body!!["message"].toString()).contains("账号已锁定")
            val id = jdbcTemplate.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long::class.java, username)
            restTemplate.exchangeJson("/api/system/users/$id/password", HttpMethod.PUT, mapOf("password" to "new-password"), adminHeaders())
            assertThat(submit(username, "new-password", device).statusCode).isEqualTo(HttpStatus.OK)
            assertThat(submit(username, "new-password", null).statusCode).isEqualTo(HttpStatus.OK)
        }
    }

    @Test
    fun browserIdsOnlyCountForAccountsTheyHaveLoggedInTo() {
        val username = newUser("victim", "right-password")
        withParam("sys.login.maxFailures", "3") {
            val other = deviceOf(submit("admin", "admin123", null))
            // 登录过别的账号、随手编造、格式不对的编号，都与没有编号一样
            listOf(other, "0".repeat(32), "../x").forEach { submit(username, "guess", it) }
            assertThat(submit(username, "right-password", null).body!!["message"].toString()).contains("账号已锁定")
            assertThat(submit(username, "right-password", other).body!!["message"].toString()).contains("账号已锁定")
        }
    }

    @Test
    fun browserIdIsHiddenFromScriptsAndOnlySentWhenLoggingIn() {
        val cookie = submit("admin", "admin123", null).headers.getFirst(HttpHeaders.SET_COOKIE)!!
        assertThat(cookie).contains("HttpOnly", "SameSite=Strict", "Path=/api/auth/login").doesNotContain("Secure")
        assertThat(submit("admin", "admin123", null, https = true).headers.getFirst(HttpHeaders.SET_COOKIE)).contains("Secure")
        assertThat(submit("admin", "bad-password", null).headers.getFirst(HttpHeaders.SET_COOKIE)).isNull()
        TestAuthClient.login(restTemplate, "admin", "admin123")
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

    /** 带着 [device] 登录，与同一个浏览器再次登录一致。 */
    private fun submit(username: String, password: String, device: String?, https: Boolean = false): ResponseEntity<JsonMap> {
        val uuid = captcha()["uuid"]
        val headers = HttpHeaders()
        device?.let { headers.add(HttpHeaders.COOKIE, "${TrustedDevices.COOKIE}=$it") }
        if (https) headers.add("X-Forwarded-Proto", "https")
        return restTemplate.exchangeJson(
            "/api/auth/login", HttpMethod.POST,
            mapOf("username" to username, "password" to password, "captcha" to CaptchaCodes.of(uuid), "captchaUuid" to uuid), headers,
        )
    }

    private fun deviceOf(response: ResponseEntity<JsonMap>): String {
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        return response.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringAfter("=").substringBefore(";")
    }

    private fun newUser(prefix: String, password: String): String {
        val username = "${prefix}_${System.nanoTime()}"
        restTemplate.exchangeJson(
            "/api/system/users", HttpMethod.POST, mapOf("username" to username, "nickname" to "锁定测试", "password" to password), adminHeaders(),
        ).also { assertThat(it.statusCode).isEqualTo(HttpStatus.OK) }
        return username
    }

    @AfterEach
    fun cleanup() {
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'known_%' OR username LIKE 'victim_%'")
    }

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
