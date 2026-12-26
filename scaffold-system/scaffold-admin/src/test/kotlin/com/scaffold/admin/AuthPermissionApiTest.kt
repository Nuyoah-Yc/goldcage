package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import java.time.OffsetDateTime
import java.time.ZoneId

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthPermissionApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var encoder: PasswordEncoder

    private var userId: Long? = null
    private var roleId: Long? = null

    @AfterEach
    fun cleanup() {
        userId?.let {
            jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", it)
            jdbc.update("DELETE FROM sys_user WHERE id = ?", it)
        }
        roleId?.let {
            jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ?", it)
            jdbc.update("DELETE FROM sys_role WHERE id = ?", it)
        }
    }

    @Test
    fun disabledOrDeletedRolesCannotSupplyMenusOrPermissions() {
        val username = readOnlyFixture()
        val headers = bearerHeaders(login(username))
        assertThat(get("/api/system/users", headers).statusCode).isEqualTo(HttpStatus.OK)
        for (update in listOf("status = 0", "status = 1, deleted = 1")) {
            jdbc.update("UPDATE sys_role SET $update WHERE id = ?", roleId)
            assertThat(data(get("/api/auth/me", headers))["permissions"]).isEqualTo(emptyList<Any>())
            assertThat(data(get("/api/auth/routes", headers))["routes"]).isEqualTo(emptyList<Any>())
            assertThat(get("/api/system/users", headers).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        }
    }

    @Test
    fun readOnlyUserGetsFilterOptionsWithoutManagementPermissions() {
        val headers = bearerHeaders(login(readOnlyFixture()))
        val options = data(get("/api/system/users/options", headers))
        assertThat(options)
            .containsEntry("roles", emptyList<Any>())
            .containsEntry("posts", emptyList<Any>())
            .containsEntry("initPassword", "")
        assertThat(options["depts"] as List<*>).isNotEmpty()
        assertThat(options.toString()).doesNotContain("phone", "email", "leader")
        assertThat(get("/api/system/dict/options/sys_normal_disable", headers).statusCode).isEqualTo(HttpStatus.OK)
        for (path in listOf("/api/system/roles", "/api/system/posts", "/api/system/configs", "/api/system/dict/data/sys_normal_disable")) {
            assertThat(get(path, headers).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        }
        assertThat(restTemplate.exchangeJson("/api/system/users", HttpMethod.POST, mapOf("username" to "blocked"), headers).statusCode)
            .isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(get("/api/system/users/options", HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(get("/api/system/dict/options/sys_normal_disable", HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun rapidReloginDoesNotReuseARevokedToken() {
        val oldToken = login("admin")
        restTemplate.exchangeJson("/api/auth/logout", HttpMethod.POST, null, bearerHeaders(oldToken))
        val newToken = login("admin")
        assertThat(oldToken).isNotEqualTo(newToken)
        assertThat(get("/api/auth/me", bearerHeaders(oldToken)).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(get("/api/auth/me", bearerHeaders(newToken)).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun databaseSessionUsesConfiguredTimezone() {
        // DB_TIMEZONE 可为 IANA 名或 UTC 偏移；会话相对 UTC 的偏移分钟数必须与配置一致（+08:00 不能被解析成 UTC-8）
        val zone = System.getenv().getOrDefault("DB_TIMEZONE", "Asia/Shanghai")
        val expectedMinutes = OffsetDateTime.now(ZoneId.of(zone)).offset.totalSeconds / 60L
        assertThat(jdbc.queryForObject("SELECT CAST(EXTRACT(TIMEZONE FROM now()) / 60 AS BIGINT)", Long::class.java))
            .isEqualTo(expectedMinutes)
    }

    private fun readOnlyFixture(): String {
        val name = "auth_read_${System.nanoTime()}"
        jdbc.update("INSERT INTO sys_role (role_name, role_code, data_scope, status, deleted) VALUES (?, ?, 'SELF', 1, 0)", name, name)
        val newRoleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE role_code = ?", Long::class.java, name)
        roleId = newRoleId
        jdbc.update(
            "INSERT INTO sys_user (username, password, nickname, dept_id, status, deleted, create_by) VALUES (?, ?, ?, 5, 1, 0, ?)",
            name, encoder.encode("admin123"), name, name,
        )
        val newUserId = jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long::class.java, name)
        userId = newUserId
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", newUserId, newRoleId)
        jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (?, 101)", newRoleId)
        return name
    }

    private fun login(username: String): String = TestAuthClient.login(restTemplate, username, "admin123")

    private fun get(path: String, headers: HttpHeaders): ResponseEntity<JsonMap> = restTemplate.getJson(path, headers)

    private fun data(response: ResponseEntity<JsonMap>): JsonMap {
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        @Suppress("UNCHECKED_CAST")
        return response.body!!["data"] as JsonMap
    }
}
