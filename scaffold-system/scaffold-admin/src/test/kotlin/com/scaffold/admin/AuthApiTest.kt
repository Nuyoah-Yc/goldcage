package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var passwordEncoder: PasswordEncoder

    @Test
    fun loginReturnsTokenAndCurrentUserInfoUsesBearerToken() {
        val response = restTemplate.getJson("/api/auth/me", bearerHeaders(loginAsAdmin()))

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val data = dataOf(response.body)
        assertThat(data).containsEntry("username", "admin")
        assertThat(data).containsEntry("nickname", "周明远")
        assertThat(data["roles"] as List<*>).contains("super_admin")
        assertThat(data["permissions"] as List<*>).contains("system:user:list")
    }

    @Test
    fun routesReturnsAuthorizedMenuTree() {
        val response = restTemplate.getJson("/api/auth/routes", bearerHeaders(loginAsAdmin()))

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(mapList(dataOf(response.body)["routes"]).map { it["path"] }).contains("/dashboard", "/system")
    }

    @Test
    fun protectedEndpointWithoutTokenReturnsUnifiedUnauthorizedResponse() {
        val response = restTemplate.exchange("/api/auth/me", HttpMethod.GET, HttpEntity.EMPTY, MAP_TYPE)

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(response.body).containsEntry("code", 401)
        assertThat(response.body).containsEntry("message", "未认证或登录已过期")
        assertThat(response.body!!["traceId"]).isNotNull()
    }

    @Test
    fun logoutRevokesToken() {
        val headers = bearerHeaders(loginAsAdmin())

        val logoutResponse = restTemplate.exchangeJson("/api/auth/logout", HttpMethod.POST, null, headers)

        assertThat(logoutResponse.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(logoutResponse.body).containsEntry("code", 200)

        val meResponse = restTemplate.getJson("/api/auth/me", headers)

        assertThat(meResponse.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(meResponse.body).containsEntry("code", 401)
    }

    @Test
    fun revokedTokenCannotReadRoutes() {
        val headers = bearerHeaders(loginAsAdmin())
        restTemplate.exchangeJson("/api/auth/logout", HttpMethod.POST, null, headers)

        val response = restTemplate.getJson("/api/auth/routes", headers)

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(response.body).containsEntry("message", "未认证或登录已过期")
    }

    @Test
    fun loginWithWrongPasswordReturnsBusinessError() {
        val response = TestAuthClient.loginResponse(restTemplate, "admin", "bad-password")

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body).containsEntry("code", 400)
        assertThat(response.body!!["message"].toString()).startsWith("账号或密码错误，还可尝试")
    }

    @Test
    fun loginValidationReportsMissingFieldName() {
        val response = restTemplate.exchange(
            "/api/auth/login",
            HttpMethod.POST,
            HttpEntity(mapOf("password" to "admin123")),
            MAP_TYPE,
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body).containsEntry("message", "username 不能为空")
    }

    @Test
    fun authenticatedUserCanChangeOwnPassword() {
        val username = "pwd_${System.nanoTime()}"
        insertUser(username, "oldPwd123", "改密测试用户")
        try {
            val headers = bearerHeaders(login(username, "oldPwd123"))

            val response = restTemplate.exchangeJson(
                "/api/auth/password",
                HttpMethod.PUT,
                mapOf("oldPassword" to "oldPwd123", "newPassword" to "newPwd123"),
                headers,
            )
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            assertThat(response.body).containsEntry("code", 200)

            val oldPasswordLogin = TestAuthClient.loginResponse(restTemplate, username, "oldPwd123")
            assertThat(oldPasswordLogin.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)

            // 改密前签发的 token（含当前会话）全部作废，新登录不受影响
            assertThat(restTemplate.getJson("/api/auth/me", headers).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
            val newHeaders = bearerHeaders(login(username, "newPwd123"))
            assertThat(restTemplate.getJson("/api/auth/me", newHeaders).statusCode).isEqualTo(HttpStatus.OK)
        } finally {
            jdbcTemplate.update("DELETE FROM sys_user WHERE username = ?", username)
        }
    }

    @Test
    fun successfulLoginRecordsLastLoginTime() {
        val username = "last_${System.nanoTime()}"
        insertUser(username, "loginPwd123", "登录时间测试用户")
        val countWithLoginTime = "SELECT COUNT(*) FROM sys_user WHERE username = ? AND last_login_time IS NOT NULL"
        try {
            assertThat(jdbcTemplate.queryForObject(countWithLoginTime, Int::class.java, username)).isZero()
            assertThat(login(username, "loginPwd123")).isNotBlank()
            assertThat(jdbcTemplate.queryForObject(countWithLoginTime, Int::class.java, username)).isEqualTo(1)
        } finally {
            jdbcTemplate.update("DELETE FROM sys_user WHERE username = ?", username)
            jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = ?", username)
        }
    }

    @Test
    fun loginLogRecordsClientAndEventType() {
        val username = "client_${System.nanoTime()}"
        insertUser(username, "loginPwd123", "登录日志测试用户")
        try {
            TestAuthClient.loginResponse(restTemplate, username, "wrongPwd123")
            val headers = bearerHeaders(login(username, "loginPwd123"))
            restTemplate.exchangeJson("/api/auth/logout", HttpMethod.POST, null, headers)

            val logs = jdbcTemplate.queryForList(
                "SELECT event_type, status, ip FROM sys_login_log WHERE username = ? ORDER BY id",
                username,
            )
            assertThat(logs.map { it["event_type"] to (it["status"] as Number).toInt() })
                .containsExactly("LOGIN" to 0, "LOGIN" to 1, "LOGOUT" to 1)
            assertThat(logs).allMatch { !(it["ip"] as String?).isNullOrBlank() }
        } finally {
            jdbcTemplate.update("DELETE FROM sys_user WHERE username = ?", username)
            jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = ?", username)
        }
    }

    private fun insertUser(username: String, password: String, nickname: String) {
        jdbcTemplate.update(
            """
            INSERT INTO sys_user (username, password, nickname, status, deleted, create_by, update_by)
            VALUES (?, ?, ?, 1, 0, 'it', 'it')
            """.trimIndent(),
            username,
            passwordEncoder.encode(password),
            nickname,
        )
    }

    private fun loginAsAdmin(): String = login("admin", "admin123")

    private fun login(username: String, password: String): String = TestAuthClient.login(restTemplate, username, password)
}
