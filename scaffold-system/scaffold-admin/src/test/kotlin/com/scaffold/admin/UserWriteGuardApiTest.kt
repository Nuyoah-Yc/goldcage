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

/** 用户写接口的防护：超级管理员角色与账号、数据权限范围、内置管理员，以及账号变更后的会话作废。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserWriteGuardApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var encoder: PasswordEncoder

    @AfterEach
    fun cleanup() {
        for (userId in jdbc.queryForList("SELECT id FROM sys_user WHERE username LIKE 'guard_%'", Long::class.java)) {
            jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", userId)
            jdbc.update("DELETE FROM sys_user_post WHERE user_id = ?", userId)
            jdbc.update("DELETE FROM sys_user WHERE id = ?", userId)
        }
        for (roleId in jdbc.queryForList("SELECT id FROM sys_role WHERE role_code LIKE 'guard_%'", Long::class.java)) {
            jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ?", roleId)
            jdbc.update("DELETE FROM sys_role WHERE id = ?", roleId)
        }
    }

    @Test
    fun nonSuperAdminCannotGrantSuperAdminRole() {
        val suffix = System.nanoTime().toString()
        val operatorId = insertOperator("guard_grant_$suffix", "ALL")
        val headers = headersOf("guard_grant_$suffix")

        val promoteSelf = put("/api/system/users/$operatorId", mapOf("roleIds" to listOf(SUPER_ADMIN_ROLE_ID)), headers)
        assertRejected(promoteSelf, "只有超级管理员才能授予超级管理员角色")
        assertThat(roleIdsOf(operatorId)).doesNotContain(SUPER_ADMIN_ROLE_ID).hasSize(1)

        val createSuperAdmin = restTemplate.exchangeJson(
            "/api/system/users",
            HttpMethod.POST,
            mapOf(
                "username" to "guard_new_$suffix",
                "nickname" to "越权新增用户",
                "password" to "admin123",
                "deptId" to 6,
                "roleIds" to listOf(4, SUPER_ADMIN_ROLE_ID),
            ),
            headers,
        )
        assertRejected(createSuperAdmin, "只有超级管理员才能授予超级管理员角色")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = ?", Long::class.java, "guard_new_$suffix"))
            .isEqualTo(0L)

        assertThat(roleOptionIds(headers)).isNotEmpty().doesNotContain(SUPER_ADMIN_ROLE_ID)
        assertThat(roleOptionIds(headersOf("admin"))).contains(SUPER_ADMIN_ROLE_ID)
    }

    @Test
    fun nonSuperAdminCannotOperateSuperAdminAccounts() {
        val suffix = System.nanoTime().toString()
        insertOperator("guard_takeover_$suffix", "ALL")
        val superAdminId = insertUser("guard_super_$suffix", 6L, SUPER_ADMIN_ROLE_ID)
        val headers = headersOf("guard_takeover_$suffix")
        val message = "只有超级管理员才能操作超级管理员账号"

        for (targetId in listOf(BUILTIN_ADMIN_ID, superAdminId)) {
            assertRejected(put("/api/system/users/$targetId", mapOf("nickname" to "被改名"), headers), message)
            assertRejected(put("/api/system/users/$targetId/password", mapOf("password" to "Hacked@123"), headers), message)
        }
        assertRejected(put("/api/system/users/$superAdminId/status", mapOf("status" to 0), headers), message)
        assertRejected(restTemplate.exchangeJson("/api/system/users/$superAdminId", HttpMethod.DELETE, null, headers), message)

        // 密码、状态均未被改动，仍可用原密码登录
        assertThat(TestAuthClient.login(restTemplate, "guard_super_$suffix", "admin123")).isNotBlank()
        assertThat(TestAuthClient.login(restTemplate, "admin", "admin123")).isNotBlank()
    }

    @Test
    fun userWritesAreLimitedToOperatorDataScope() {
        val suffix = System.nanoTime().toString()
        insertOperator("guard_dept_$suffix", "DEPT")
        val insideId = insertUser("guard_inside_$suffix", 6L, null)
        val outsideId = insertUser("guard_outside_$suffix", 8L, null)
        val headers = headersOf("guard_dept_$suffix")

        for (response in writeAll(outsideId, headers)) {
            assertRejected(response, "用户不存在或已删除")
        }
        assertThat(TestAuthClient.login(restTemplate, "guard_outside_$suffix", "admin123")).isNotBlank()

        for (response in writeAll(insideId, headers)) {
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        }
        assertThat(jdbc.queryForObject("SELECT deleted FROM sys_user WHERE id = ?", Int::class.java, insideId)).isEqualTo(1)
    }

    @Test
    fun superAdminCanGrantRoleAndOperateSuperAdminAccounts() {
        val suffix = System.nanoTime().toString()
        val userId = insertUser("guard_promoted_$suffix", 6L, null)
        val headers = headersOf("admin")

        assertThat(put("/api/system/users/$userId", mapOf("roleIds" to listOf(SUPER_ADMIN_ROLE_ID)), headers).statusCode)
            .isEqualTo(HttpStatus.OK)
        assertThat(roleIdsOf(userId)).containsExactly(SUPER_ADMIN_ROLE_ID)
        for (response in writeAll(userId, headers)) {
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        }
    }

    @Test
    fun builtinAdminCannotBeDisabledOrLoseSuperAdminRole() {
        val headers = headersOf("admin")
        val path = "/api/system/users/$BUILTIN_ADMIN_ID"

        assertRejected(put(path, mapOf("status" to 0), headers), "内置管理员不允许停用")
        assertRejected(put(path, mapOf("roleIds" to emptyList<Long>()), headers), "内置管理员的超级管理员角色不允许移除")
        assertRejected(put(path, mapOf("status" to 5), headers), "用户状态只能为正常或停用")
        assertThat(roleIdsOf(BUILTIN_ADMIN_ID)).contains(SUPER_ADMIN_ROLE_ID)
        assertThat(TestAuthClient.login(restTemplate, "admin", "admin123")).isNotBlank()
    }

    @Test
    fun existingSessionsAreRevokedWhenAccountIsResetDisabledOrDeleted() {
        val suffix = System.nanoTime().toString()
        val admin = headersOf("admin")
        val actions = mapOf(
            "reset" to { id: Long -> put("/api/system/users/$id/password", mapOf("password" to "Yy@123456"), admin) },
            "disable" to { id: Long -> put("/api/system/users/$id/status", mapOf("status" to 0), admin) },
            "edit" to { id: Long -> put("/api/system/users/$id", mapOf("status" to 0), admin) },
            "delete" to { id: Long -> restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, admin) },
        )
        for ((name, action) in actions) {
            val username = "guard_${name}_$suffix"
            val userId = insertUser(username, 6L, null)
            val sessions = listOf(headersOf(username), headersOf(username))
            for (session in sessions) {
                assertThat(restTemplate.getJson("/api/auth/me", session).statusCode).isEqualTo(HttpStatus.OK)
            }

            assertThat(action(userId).statusCode).describedAs(name).isEqualTo(HttpStatus.OK)

            for (session in sessions) {
                assertThat(restTemplate.getJson("/api/auth/me", session).statusCode).describedAs(name).isEqualTo(HttpStatus.UNAUTHORIZED)
            }
        }
    }

    /** 能编辑用户、角色或菜单的人，都不能借此得到自己没有的权限。 */
    @Test
    fun operatorsCannotGrantMoreThanTheyHold() {
        val suffix = System.nanoTime().toString()
        val operatorId = insertOperator("guard_limit_$suffix", "DEPT")
        val ownRole = roleIdsOf(operatorId).single()
        jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission IN ('system:role:add', 'system:role:edit', 'system:menu:edit')", ownRole)
        val strongRole = insertRole("guard_strong_$suffix", "SELF", "desktop:instance:connect")
        val wideRole = insertRole("guard_wide_$suffix", "ALL")
        val sameRole = insertRole("guard_same_$suffix", "DEPT", "system:user:list")
        val strongUser = insertUser("guard_boss_$suffix", 6L, strongRole)
        val headers = headersOf("guard_limit_$suffix")
        val desktopMenus = jdbc.queryForList("SELECT id FROM sys_menu WHERE permission LIKE 'desktop:%'", Long::class.java)
        val ownMenus = jdbc.queryForList("SELECT menu_id FROM sys_role_menu WHERE role_id = ?", Long::class.java, ownRole)

        assertRejected(put("/api/system/roles/$ownRole", mapOf("menuIds" to ownMenus + desktopMenus), headers), "不能授予自己没有的菜单或按钮权限")
        assertRejected(put("/api/system/roles/$ownRole", mapOf("dataScope" to "ALL"), headers), "不能授予超出自己范围的数据权限")
        assertRejected(put("/api/system/roles/$ownRole", mapOf("dataScope" to "CUSTOM", "deptIds" to listOf(8)), headers), "不能授予超出自己范围的数据权限")
        assertRejected(put("/api/system/users/$operatorId", mapOf("roleIds" to listOf(ownRole, strongRole)), headers), "不能分配权限超出自己的角色")
        assertRejected(put("/api/system/users/$operatorId", mapOf("roleIds" to listOf(ownRole, wideRole)), headers), "不能授予超出自己范围的数据权限")
        assertRejected(put("/api/system/users/$operatorId", mapOf("deptId" to 1), headers), "只能选择自己数据权限范围内的部门")
        assertRejected(put("/api/system/users/$strongUser/password", mapOf("password" to "Taken@123"), headers), "不能重置权限超出自己的账号")
        val held = jdbc.queryForObject("SELECT id FROM sys_menu WHERE permission = 'system:user:list'", Long::class.java)!!
        assertRejected(put("/api/system/menus/$held", mapOf("permission" to "desktop:instance:connect"), headers), "只有超级管理员才能修改权限标识")
        assertThat(roleIdsOf(operatorId)).containsExactly(ownRole)

        // 自己有的可以给别人；对方原有的更大权限可以保留，不影响改其他字段
        val colleague = insertUser("guard_peer_$suffix", 6L, null)
        assertThat(put("/api/system/users/$colleague", mapOf("roleIds" to listOf(sameRole), "deptId" to 6), headers).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(put("/api/system/users/$strongUser", mapOf("nickname" to "改名", "roleIds" to listOf(strongRole)), headers).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(put("/api/system/roles/$ownRole", mapOf("menuIds" to ownMenus, "dataScope" to "DEPT"), headers).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun menusCannotBeEditedIntoAnUnusableState() {
        val headers = headersOf("admin")
        val menuPage = jdbc.queryForObject("SELECT id FROM sys_menu WHERE permission = 'system:menu:list'", Long::class.java)!!
        val parent = jdbc.queryForObject("SELECT parent_id FROM sys_menu WHERE id = ?", Long::class.java, menuPage)!!

        assertRejected(put("/api/system/menus/$menuPage", mapOf("status" to 0), headers), "停用菜单管理后无法再从页面恢复，不能停用")
        assertRejected(put("/api/system/menus/$menuPage", mapOf("path" to "/"), headers), "菜单的路由地址不能为空或根路径")
        assertRejected(put("/api/system/menus/$menuPage", mapOf("parentId" to menuPage), headers), "上级菜单不能是自己或自己的下级")
        assertRejected(put("/api/system/menus/$parent", mapOf("parentId" to menuPage), headers), "上级菜单不能是自己或自己的下级")
    }

    /** 依次执行修改、停用、重置密码、删除。 */
    private fun writeAll(userId: Long, headers: HttpHeaders): List<ResponseEntity<JsonMap>> = listOf(
        put("/api/system/users/$userId", mapOf("nickname" to "已修改"), headers),
        put("/api/system/users/$userId/status", mapOf("status" to 0), headers),
        put("/api/system/users/$userId/password", mapOf("password" to "Yy@123456"), headers),
        restTemplate.exchangeJson("/api/system/users/$userId", HttpMethod.DELETE, null, headers),
    )

    private fun put(path: String, body: Any, headers: HttpHeaders): ResponseEntity<JsonMap> =
        restTemplate.exchangeJson(path, HttpMethod.PUT, body, headers)

    private fun assertRejected(response: ResponseEntity<JsonMap>, message: String) {
        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body).containsEntry("message", message)
    }

    private fun roleIdsOf(userId: Long): List<Long> =
        jdbc.queryForList("SELECT role_id FROM sys_user_role WHERE user_id = ?", Long::class.java, userId)

    private fun roleOptionIds(headers: HttpHeaders): List<Long> =
        mapList(dataOf(restTemplate.getJson("/api/system/users/options", headers).body)["roles"]).map { (it["id"] as Number).toLong() }

    /** 位于应用开发部（id=6）、拥有全部用户管理权限但不是超级管理员的操作者。 */
    private fun insertOperator(name: String, dataScope: String): Long {
        jdbc.update(
            "INSERT INTO sys_role (role_name, role_code, data_scope, status, deleted) VALUES (?, ?, ?, 1, 0)",
            name, name, dataScope,
        )
        val roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE role_code = ?", Long::class.java, name)!!
        jdbc.update(
            "INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission LIKE 'system:user:%'",
            roleId,
        )
        return insertUser(name, 6L, roleId)
    }

    private fun insertRole(name: String, dataScope: String, vararg permissions: String): Long {
        jdbc.update("INSERT INTO sys_role (role_name, role_code, data_scope, status, deleted) VALUES (?, ?, ?, 1, 0)", name, name, dataScope)
        val roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE role_code = ?", Long::class.java, name)!!
        permissions.forEach { jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission = ?", roleId, it) }
        return roleId
    }

    private fun insertUser(username: String, deptId: Long, roleId: Long?): Long {
        jdbc.update(
            "INSERT INTO sys_user (username, password, nickname, dept_id, status, deleted, create_by) VALUES (?, ?, ?, ?, 1, 0, 'it')",
            username, encoder.encode("admin123"), username, deptId,
        )
        val userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long::class.java, username)!!
        if (roleId != null) {
            jdbc.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", userId, roleId)
        }
        return userId
    }

    private fun headersOf(username: String): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, username, "admin123"))

    companion object {
        private const val BUILTIN_ADMIN_ID = 1L
        private const val SUPER_ADMIN_ROLE_ID = 1L
    }
}
