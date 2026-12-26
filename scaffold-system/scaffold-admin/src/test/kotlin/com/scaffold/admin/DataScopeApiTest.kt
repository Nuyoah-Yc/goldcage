package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DataScopeApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @AfterEach
    fun cleanup() {
        for (userId in jdbcTemplate.queryForList("SELECT id FROM sys_user WHERE username LIKE 'scope_%'", Long::class.java)) {
            jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id = ?", userId)
            jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", userId)
        }
        for (roleId in jdbcTemplate.queryForList("SELECT id FROM sys_role WHERE role_code LIKE 'scope_%'", Long::class.java)) {
            jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId)
            jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id = ?", roleId)
            jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", roleId)
        }
    }

    @Test
    fun selfDataScopeLimitsUserListAndExportToCurrentUser() {
        val suffix = System.nanoTime().toString()
        val roleId = insertRole("scope_self_$suffix", "SELF")
        insertUser("scope_self_owner_$suffix", "本人用户", 6L, roleId)
        insertUser("scope_self_peer_$suffix", "同部门用户", 6L, null)

        val headers = bearerHeaders(login("scope_self_owner_$suffix"))

        val users = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&keyword=scope_self_", headers)

        assertThat(users.statusCode).isEqualTo(HttpStatus.OK)
        val page = dataOf(users.body)
        assertThat((page["total"] as Number).toLong()).isEqualTo(1L)
        assertThat(rowsOf(page).map { it["username"] }).containsExactly("scope_self_owner_$suffix")

        val export = restTemplate.getSheet("/api/system/users/export?keyword=scope_self_", headers)

        assertThat(export.map { it[0] }).contains("scope_self_owner_$suffix").doesNotContain("scope_self_peer_$suffix")
    }

    @Test
    fun deptAndChildDataScopeIncludesCurrentDeptAndChildren() {
        val suffix = System.nanoTime().toString()
        val roleId = insertRole("scope_tree_$suffix", "DEPT_AND_CHILD")
        insertUser("scope_tree_owner_$suffix", "部门负责人", 2L, roleId)
        insertUser("scope_tree_child_$suffix", "子部门用户", 5L, null)
        insertUser("scope_tree_other_$suffix", "其他部门用户", 8L, null)

        val headers = bearerHeaders(login("scope_tree_owner_$suffix"))

        val users = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&keyword=scope_tree_", headers)

        assertThat(users.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(rowsOf(dataOf(users.body)).map { it["username"] })
            .containsExactly("scope_tree_owner_$suffix", "scope_tree_child_$suffix")
    }

    @Test
    fun customDataScopeIncludesConfiguredDepartments() {
        val suffix = System.nanoTime().toString()
        val roleId = insertRole("scope_custom_$suffix", "CUSTOM")
        jdbcTemplate.update("INSERT INTO sys_role_dept (role_id, dept_id) VALUES (?, 8)", roleId)
        insertUser("scope_custom_owner_$suffix", "审批专员", 6L, roleId)
        insertUser("scope_custom_allowed_$suffix", "授权部门用户", 8L, null)
        insertUser("scope_custom_denied_$suffix", "未授权部门用户", 11L, null)

        val headers = bearerHeaders(login("scope_custom_owner_$suffix"))

        val users = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&keyword=scope_custom_", headers)

        assertThat(users.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(rowsOf(dataOf(users.body)).map { it["username"] })
            .containsExactly("scope_custom_owner_$suffix", "scope_custom_allowed_$suffix")
    }

    private fun insertRole(code: String, dataScope: String): Long {
        jdbcTemplate.update(
            """
            INSERT INTO sys_role (role_name, role_code, data_scope, sort, status, builtin, remark, create_by, update_by)
            VALUES (?, ?, ?, 99, 1, 0, '数据权限集成测试', 'it', 'it')
            """.trimIndent(),
            "数据权限测试角色", code, dataScope,
        )
        val roleId = jdbcTemplate.queryForObject("SELECT id FROM sys_role WHERE role_code = ?", Long::class.java, code)!!
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (?, 101)", roleId)
        return roleId
    }

    private fun insertUser(username: String, nickname: String, deptId: Long, roleId: Long?) {
        jdbcTemplate.update(
            """
            INSERT INTO sys_user (username, password, nickname, dept_id, status, deleted, create_by, update_by)
            VALUES (?, ?, ?, ?, 1, 0, 'it', 'it')
            """.trimIndent(),
            username, ADMIN123_HASH, nickname, deptId,
        )
        if (roleId != null) {
            val userId = jdbcTemplate.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long::class.java, username)
            jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", userId, roleId)
        }
    }

    private fun login(username: String): String = TestAuthClient.login(restTemplate, username, "admin123")

    companion object {
        /** admin123 的 BCrypt 摘要 */
        private const val ADMIN123_HASH = "\$2b\$10\$L7q28dpKkcfrrUzfvZebqe7pvxcKpaSgh7EUenf9Q5z2LiYKxDpIu"
    }
}
