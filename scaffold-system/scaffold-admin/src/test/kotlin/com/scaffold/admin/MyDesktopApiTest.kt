package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration

/** 把桌面分配给使用人，以及使用人在「我的桌面」里能做和不能做的事。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MyDesktopApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var engine: FakeContainerEngine

    @Value("\${scaffold.desktop.backup-dir}")
    private lateinit var backupDirectory: Path

    @LocalServerPort
    private var port = 0

    private val admin: HttpHeaders by lazy { bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123")) }

    @BeforeEach
    @AfterEach
    fun cleanup() {
        engine.reset()
        backupDirectory.toFile().deleteRecursively()
        jdbcTemplate.update("DELETE FROM desktop_user")
        jdbcTemplate.update("DELETE FROM desktop_instance")
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'mine_%')")
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN (SELECT id FROM sys_user WHERE username LIKE 'mine_%')")
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'mine_%'")
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'mine_%'")
    }

    // ── 使用 ──

    /** 使用人不需要任何角色；看到的内容里没有代理、容器名和数据卷。 */
    @Test
    @Suppress("UNCHECKED_CAST")
    fun assignedUserOperatesTheDesktopWithoutAnyRole() {
        val user = user()
        val id = create("name" to "设计组", "remark" to "只给管理员看的备注", "proxyHost" to "secret-proxy.example", "userIds" to listOf(user.id), "start" to true)
        await(id, "running")

        val mine = mine(user).single()
        assertThat(mine).containsEntry("name", "设计组").containsEntry("status", "running").containsEntry("problem", null)
        assertThat(mine["endpoint"] as JsonMap).containsEntry("localPort", 5444)
        val text = restTemplate.exchange("/api/my/desktops", HttpMethod.GET, HttpEntity<Any>(user.headers), String::class.java).body!!
        assertThat(text).doesNotContain("secret-proxy", "备注", "goldcage-desktop", "desktop_data_", "-gateway", "oginPassword")

        assertThat(dataOf(call(user, id, "connection").body)["loginPassword"] as String).hasSize(24)
        val screen = restTemplate.exchange("/api/my/desktops/$id/screen", HttpMethod.GET, HttpEntity<Any>(user.headers), ByteArray::class.java)
        assertThat(screen.headers.contentType).isEqualTo(MediaType.IMAGE_JPEG)

        for ((action, status) in listOf("stop" to "stopped", "start" to "running", "restart" to "running")) {
            assertThat(call(user, id, action).statusCode).describedAs(action).isEqualTo(HttpStatus.OK)
            await(id, status)
        }
        val logged = jdbcTemplate.queryForList("SELECT action FROM sys_oper_log WHERE module = '我的桌面' AND oper_name = ?", String::class.java, user.name)
        assertThat(logged).contains("打开", "启动", "停止", "重启")
        // 管理端仍然要权限码
        assertThat(restTemplate.getJson("/api/desktop/instances", user.headers).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    fun desktopsOfOthersAreInvisibleAndUntouchable() {
        val owner = user()
        val other = user()
        val id = create("name" to "别人的", "userIds" to listOf(owner.id))

        assertThat(mine(other)).isEmpty()
        // 管理员没有分配给自己的，也不会出现在自己的「我的桌面」里
        assertThat(mine(User(1, "admin", admin))).isEmpty()
        for (action in listOf("start", "stop", "restart", "connection")) {
            val response = call(other, id, action)
            assertThat(response.statusCode).describedAs(action).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(response.body!!["message"]).describedAs(action).isEqualTo("桌面不存在，或没有分配给你")
        }
        assertThat(restTemplate.getJson("/api/my/desktops/$id/screen", other.headers).statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(engine.containers).isEmpty()
        assertThat(restTemplate.getJson("/api/my/desktops", HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(restTemplate.getJson("/api/my/desktops/stream", HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun problemsAreExplainedWithoutInternalDetails() {
        val user = user()
        val id = create("name" to "启动失败", "userIds" to listOf(user.id))
        assertThat(mine(user).single()).describedAs("还没有容器时，对使用人来说就是没启动").containsEntry("status", "stopped")

        engine.createFailure = "no such image: internal-registry.example/secret"
        call(user, id, "start")
        awaitUntil { mine(user).single()["problem"] != null }
        assertThat(mine(user).single()["problem"] as String).contains("联系管理员").doesNotContain("internal-registry")
    }

    /** 停止会放弃进行中的备份，这只能由管理员决定。 */
    @Test
    fun usersCannotInterruptABackup() {
        val user = user()
        val id = create("name" to "备份中", "userIds" to listOf(user.id), "start" to true)
        await(id, "running")
        engine.beforeArchive = { Thread.sleep(500) }

        restTemplate.exchangeJson("/api/desktop/instances/$id/backup", HttpMethod.POST, emptyMap<String, Any>(), admin)
        await(id, "backing_up")
        assertThat(call(user, id, "stop").body!!["message"] as String).contains("正在备份")
        await(id, "running")
        assertThat(listDataOf(restTemplate.getJson("/api/desktop/backups", admin).body)).hasSize(1)
    }

    @Test
    fun streamOnlyPushesOwnDesktopsAndStopsShowingThemOnceRevoked() {
        val user = user()
        val id = create("name" to "推送", "userIds" to listOf(user.id))
        create("name" to "无关")
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/api/my/desktops/stream")).header("Authorization", user.headers.getFirst(HttpHeaders.AUTHORIZATION)).build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofInputStream())
        assertThat(response.headers().firstValue("x-accel-buffering")).hasValue("no")
        response.body().bufferedReader().use { reader ->
            fun next(matches: (String) -> Boolean) = generateSequence { reader.readLine() }.filter { it.startsWith("data:") }.first(matches)
            assertThat(next { true }).contains("推送").doesNotContain("无关")
            update(id, "userIds" to emptyList<Long>())
            assertThat(next { "推送" !in it }).contains("\"desktops\":[]")
        }
    }

    // ── 分配 ──

    /** 移除使用人后换掉密码，重启前其他人仍能用原来的密码打开。 */
    @Test
    fun removingAUserReplacesThePasswordAtTheNextRestart() {
        val leaving = user()
        val staying = user()
        val id = create("name" to "共用", "userIds" to listOf(leaving.id, staying.id), "start" to true)
        await(id, "running")
        val password = password(staying, id)

        assertThat(update(id, "remark" to "只改备注")).isFalse()
        assertThat(update(id, "userIds" to listOf(staying.id, leaving.id))).describedAs("使用人没有变化").isFalse()
        assertThat(password(staying, id)).isEqualTo(password)

        assertThat(update(id, "userIds" to listOf(staying.id))).isTrue()
        assertThat(mine(leaving)).isEmpty()
        assertThat(call(leaving, id, "connection").statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(password(staying, id)).describedAs("还没有重启").isEqualTo(password)
        assertThat(mine(staying).single()).containsEntry("pendingRestart", true)

        call(staying, id, "restart")
        await(id, "running")
        assertThat(password(staying, id)).hasSize(24).isNotEqualTo(password)
        assertThat(update(id, "userIds" to listOf(staying.id, leaving.id))).describedAs("增加使用人不用换密码").isFalse()
    }

    @Test
    fun disabledAndDeletedAccountsLoseAccess() {
        val user = user()
        val id = create("name" to "停用", "userIds" to listOf(user.id))

        jdbcTemplate.update("UPDATE sys_user SET status = 0 WHERE id = ?", user.id)
        assertThat(call(user, id, "start").statusCode).isNotEqualTo(HttpStatus.OK)
        assertThat(users(id)).singleElement().satisfies({ assertThat(it).containsEntry("active", false) })
        jdbcTemplate.update("UPDATE sys_user SET deleted = 1 WHERE id = ?", user.id)
        assertThat(users(id)).isEmpty()
        assertThat(engine.containers).isEmpty()
    }

    @Test
    fun assigningNeedsItsOwnPermissionAndStaysWithinTheDataScope() {
        val outsider = user(dept = 11)
        val editor = user("DEPT", "desktop:instance:list", "desktop:instance:add", "desktop:instance:edit")
        val body = mapOf("name" to "部门的", "userIds" to listOf(editor.id))
        assertThat(message("/api/desktop/instances", HttpMethod.POST, body, editor)).isEqualTo("没有分配使用人的权限")
        assertThat(dataOf(restTemplate.getJson("/api/desktop/instances/options", editor.headers).body)["users"]).isNull()

        val manager = user("DEPT", "desktop:instance:list", "desktop:instance:add", "desktop:instance:edit", "desktop:instance:assign")
        val options = mapList(dataOf(restTemplate.getJson("/api/desktop/instances/options", manager.headers).body)["users"]).map { (it["id"] as Number).toLong() }
        assertThat(options).contains(manager.id, editor.id).doesNotContain(outsider.id)
        val id = idOf(restTemplate.exchangeJson("/api/desktop/instances", HttpMethod.POST, body, manager.headers).body)
        assertThat(message("/api/desktop/instances/$id", HttpMethod.PUT, mapOf("userIds" to listOf(editor.id, outsider.id)), manager)).contains("不在你的管理范围内")

        // 没有分配权限时，照样可以改其他配置；管理员选的范围外的人会保留
        update(id, "userIds" to listOf(editor.id, outsider.id))
        assertThat(message("/api/desktop/instances/$id", HttpMethod.PUT, mapOf("remark" to "改备注"), editor)).isEqualTo("操作成功")
        assertThat(message("/api/desktop/instances/$id", HttpMethod.PUT, mapOf("userIds" to emptyList<Long>()), editor)).isEqualTo("没有分配使用人的权限")
        assertThat(users(id).map { (it["userId"] as Number).toLong() }).containsExactlyInAnyOrder(editor.id, outsider.id)
    }

    // ── 辅助 ──

    private class User(val id: Long, val name: String, val headers: HttpHeaders)

    /** 建一个用户并登录；不传权限码时没有任何角色。 */
    private fun user(dataScope: String = "", vararg permissions: String, dept: Long = 6): User {
        val name = "mine_${System.nanoTime()}"
        val id = jdbcTemplate.queryForObject(
            "INSERT INTO sys_user (username, password, nickname, dept_id, status) SELECT ?, password, '使用人', ?, 1 FROM sys_user WHERE username = 'admin' RETURNING id",
            Long::class.java, name, dept,
        )!!
        if (permissions.isNotEmpty()) {
            val role = jdbcTemplate.queryForObject(
                "INSERT INTO sys_role (role_name, role_code, data_scope, sort, status) VALUES (?, ?, ?, 99, 1) RETURNING id", Long::class.java, name, name, dataScope,
            )!!
            jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", id, role)
            permissions.forEach { jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission = ?", role, it) }
        }
        return User(id, name, bearerHeaders(TestAuthClient.login(restTemplate, name, "admin123")))
    }

    private fun mine(user: User): List<JsonMap> = mapList(dataOf(restTemplate.getJson("/api/my/desktops", user.headers).body)["desktops"])

    private fun call(user: User, id: Long, action: String): ResponseEntity<JsonMap> =
        restTemplate.exchangeJson("/api/my/desktops/$id/$action", HttpMethod.POST, emptyMap<String, Any>(), user.headers)

    private fun password(user: User, id: Long): String = dataOf(call(user, id, "connection").body)["loginPassword"] as String

    private fun message(path: String, method: HttpMethod, body: Any, user: User): String =
        restTemplate.exchangeJson(path, method, body, user.headers).body!!["message"] as String

    private fun create(vararg fields: Pair<String, Any?>): Long {
        val response = restTemplate.exchangeJson("/api/desktop/instances", HttpMethod.POST, mapOf(*fields), admin)
        assertThat(response.statusCode).describedAs("${response.body}").isEqualTo(HttpStatus.OK)
        return idOf(response.body)
    }

    private fun update(id: Long, vararg fields: Pair<String, Any?>): Boolean {
        val response = restTemplate.exchangeJson("/api/desktop/instances/$id", HttpMethod.PUT, mapOf(*fields), admin)
        assertThat(response.statusCode).describedAs("${response.body}").isEqualTo(HttpStatus.OK)
        return dataOf(response.body)["restartRequired"] as Boolean
    }

    private fun users(id: Long): List<JsonMap> =
        mapList(rowsOf(dataOf(restTemplate.getJson("/api/desktop/instances?pageSize=100", admin).body)).single { (it["id"] as Number).toLong() == id }["users"])

    private fun await(id: Long, status: String) = awaitUntil {
        mapList(dataOf(restTemplate.getJson("/api/desktop/runtime", admin).body)["instances"]).single { (it["id"] as Number).toLong() == id }["status"] == status
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition()) {
            assertThat(System.nanoTime()).describedAs("等待超时").isLessThan(deadline)
            Thread.sleep(50)
        }
    }
}
