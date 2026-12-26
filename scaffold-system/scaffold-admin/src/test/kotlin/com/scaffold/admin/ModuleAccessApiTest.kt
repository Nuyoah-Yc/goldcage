package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate

/** 业务模块接入：com.scaffold.modules 下的代码无需登记即可使用，隐藏菜单随路由下发。 */
@SpringBootTest(
    classes = [ScaffoldAdminApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["scaffold.security.anonymous-paths=/api/probe/public/**"],
)
class ModuleAccessApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @AfterEach
    fun cleanup() {
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE menu_name LIKE 'probe_%')")
        jdbcTemplate.update("DELETE FROM sys_menu WHERE menu_name LIKE 'probe_%'")
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN (SELECT id FROM sys_user WHERE username LIKE 'probe_%')")
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'probe_%'")
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'probe_%'")
        jdbcTemplate.update("DELETE FROM sys_config WHERE config_key = 'probe.limit'")
    }

    @Test
    fun configuredPathsAreAnonymousAndOthersStayProtected() {
        jdbcTemplate.update("INSERT INTO sys_config (config_name, config_key, config_value) VALUES ('模块接入测试', 'probe.limit', ' 7 ')")

        val open = restTemplate.getJson("/api/probe/public/info", HttpHeaders())

        assertThat(open.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(dataOf(open.body)).containsEntry("operator", "system").containsEntry("limit", 7)
        assertThat(restTemplate.getJson("/api/probe/orders", HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun businessRowsFollowTheDataScopeOfTheirCreator() {
        val username = "probe_self_${System.nanoTime()}"
        val userId = insertUserWithRole(username, "SELF")

        assertThat(userId).isPositive()
        assertThat(orderIds(bearerHeaders(login(username)))).containsExactly(2)
        assertThat(orderIds(bearerHeaders(login("admin")))).containsExactly(1, 2)
    }

    @Test
    fun hiddenMenusAreDeliveredAsRoutesWithVisibleFalse() {
        jdbcTemplate.update(
            """
            INSERT INTO sys_menu (parent_id, menu_name, menu_type, path, component, sort, visible, status)
            VALUES (100, 'probe_detail', 'menu', '/system/probe/:id', 'probe/detail', 99, 0, 1),
                   (100, 'probe_disabled', 'menu', '/system/probe-off', 'probe/off', 99, 1, 0)
            """
        )

        val data = dataOf(restTemplate.getJson("/api/auth/routes", bearerHeaders(login("admin"))).body)
        val system = mapList(data["routes"]).single { it["path"] == "/system" }
        val children = mapList(system["children"]).associateBy { it["name"] }

        assertThat(children["probe_detail"]).containsEntry("visible", false).containsEntry("path", "/system/probe/:id")
        assertThat(children.values.filter { it["name"] != "probe_detail" }).allMatch { it["visible"] == true }
        assertThat(children).doesNotContainKey("probe_disabled")
    }

    private fun orderIds(headers: HttpHeaders): List<Any?> {
        val response = restTemplate.getJson("/api/probe/orders", headers)
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        @Suppress("UNCHECKED_CAST")
        return response.body!!["data"] as List<Any?>
    }

    private fun login(username: String): String = TestAuthClient.login(restTemplate, username, "admin123")

    /** 复用 admin 的密码哈希建一个指定数据范围的用户。 */
    private fun insertUserWithRole(username: String, dataScope: String): Long {
        val userId = jdbcTemplate.queryForObject(
            """
            INSERT INTO sys_user (username, password, nickname, dept_id, status)
            SELECT ?, password, '模块接入测试', 6, 1 FROM sys_user WHERE username = 'admin' RETURNING id
            """,
            Long::class.java, username,
        )!!
        val roleId = jdbcTemplate.queryForObject(
            "INSERT INTO sys_role (role_name, role_code, data_scope, sort, status) VALUES (?, ?, ?, 99, 1) RETURNING id",
            Long::class.java, username, username, dataScope,
        )
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", userId, roleId)
        return userId
    }
}
