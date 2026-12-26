package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MonitorStatsApiTest {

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
        jdbc.update("DELETE FROM sys_oper_log WHERE module = ?", MODULE)
        jdbc.update("DELETE FROM sys_login_log WHERE ip = ?", PROBE_IP)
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
    fun operStatsReturnOverviewAndFullSeries() {
        // 统计的是全部日志：其他测试留下的大量快请求会拉低 P95，结果随执行顺序和机器快慢变化，所以先清空
        jdbc.update("DELETE FROM sys_oper_log")
        insertOper(0, 1, 40)
        insertOper(0, 0, 900)
        val headers = bearerHeaders(login("admin"))

        val day = data(get("/api/monitor/oper-logs/stats", headers))
        assertThat(day).containsKeys("total", "failed", "successRate", "avgCost", "p95Cost", "activeUsers", "series")
        assertThat((day["failed"] as Number).toLong()).isGreaterThanOrEqualTo(1)
        assertThat((day["p95Cost"] as Number).toLong()).isGreaterThanOrEqualTo(40)
        val series = mapList(day["series"])
        assertThat(series).hasSize(24)
        series.forEach { assertThat(it).containsKeys("bucket", "total", "failed") }

        assertThat(mapList(data(get("/api/monitor/oper-logs/stats?range=7d", headers))["series"])).hasSize(7)
        assertThat(mapList(data(get("/api/monitor/oper-logs/stats?range=30d", headers))["series"])).hasSize(30)
        assertThat(data(get("/api/monitor/oper-logs/stats?range=unknown", headers))).containsEntry("range", "24h")
    }

    @Test
    fun timelineMergesCloseOperationsIntoBlocks() {
        insertOper(0, 1, 10)
        insertOper(0, 0, 20)
        val headers = bearerHeaders(login("admin"))

        val timeline = data(get("/api/monitor/oper-logs/timeline", headers))
        assertThat(timeline["nowSec"]).isNotNull()
        val lane = mapList(timeline["lanes"]).first { it["module"] == MODULE }
        val blocks = mapList(lane["blocks"])
        assertThat(blocks).hasSize(1)
        assertThat(blocks[0])
            .containsEntry("count", 2)
            .containsEntry("failed", 1)
            .containsEntry("maxCost", 20)
            .containsKeys("startSec", "endSec", "ids")

        val past = data(get("/api/monitor/oper-logs/timeline?date=2000-01-01", headers))
        assertThat(past["nowSec"]).isNull()
        assertThat(mapList(past["lanes"])).isEmpty()
        assertThat(get("/api/monitor/oper-logs/timeline?date=bad", headers).statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
    }

    @Test
    fun loginStatsReturnOverview() {
        val stats = data(get("/api/monitor/login-logs/stats?range=7d", bearerHeaders(login("admin"))))
        assertThat(stats).containsKeys("total", "failed", "successRate", "users", "ips", "series")
        assertThat((stats["total"] as Number).toLong()).isGreaterThanOrEqualTo(1)
        assertThat(mapList(stats["series"])).hasSize(7)
    }

    @Test
    fun loginHeatmapAggregatesCellsAndFailureAnomalies() {
        repeat(6) { i ->
            jdbc.update(
                "INSERT INTO sys_login_log (username, ip, status, msg, login_time) VALUES (?, ?, 0, '密码错误', LOCALTIMESTAMP(0) - ? * INTERVAL '1 minute')",
                PROBE_USER, PROBE_IP, i,
            )
        }
        val heat = data(get("/api/monitor/login-logs/heatmap?days=7", bearerHeaders(login("admin"))))
        assertThat(heat).containsEntry("days", 7)
        assertThat((heat["threshold"] as Number).toInt()).isGreaterThanOrEqualTo(1)
        val cells = mapList(heat["cells"])
        assertThat(cells).isNotEmpty()
        cells.forEach { assertThat(it).containsKeys("dow", "hour", "total", "failed") }
        val anomalies = mapList(heat["anomalies"])
        assertThat(anomalies).anyMatch { it["kind"] == "ip" && it["key"] == PROBE_IP && (it["failed"] as Number).toLong() >= 6 }
        assertThat(anomalies).anyMatch { it["kind"] == "user" && it["key"] == PROBE_USER }
        assertThat(data(get("/api/monitor/login-logs/heatmap?days=99", bearerHeaders(login("admin"))))).containsEntry("days", 30)
    }

    @Test
    fun statsRequireLogPermissions() {
        val headers = bearerHeaders(login(readOnlyFixture()))
        for (path in listOf(
            "/api/monitor/oper-logs/stats",
            "/api/monitor/oper-logs/timeline",
            "/api/monitor/login-logs/stats",
            "/api/monitor/login-logs/heatmap",
        )) {
            assertThat(get(path, headers).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
            assertThat(get(path, HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        }
    }

    private fun insertOper(minutesAgo: Int, result: Int, cost: Long) {
        jdbc.update(
            """
            INSERT INTO sys_oper_log (module, action, oper_name, cost, result, oper_time)
            VALUES (?, '查询', 'admin', ?, ?, LOCALTIMESTAMP(0) - ? * INTERVAL '1 minute')
            """.trimIndent(),
            MODULE, cost, result, minutesAgo,
        )
    }

    private fun readOnlyFixture(): String {
        val name = "stats_read_${System.nanoTime()}"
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

    companion object {
        private val MODULE = "it_stats_${System.nanoTime()}"
        private val PROBE_IP = "10.250.${System.nanoTime() % 200}.7"
        private val PROBE_USER = "probe_${System.nanoTime()}"
    }
}
