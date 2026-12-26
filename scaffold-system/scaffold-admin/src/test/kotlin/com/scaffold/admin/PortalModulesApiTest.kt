package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PortalModulesApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun dashboardSummaryReturnsRealCountsAndActivities() {
        val response = restTemplate.getJson("/api/dashboard/summary", adminHeaders())

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val summary = dataOf(response.body)
        assertThat(mapList(summary["stats"]).map { it["key"] }).contains("users", "online", "roles", "api", "menus", "depts")
        assertThat(summary["trend"] as List<*>).hasSize(24)
        assertThat(mapList(summary["activities"])[0]).containsKeys("who", "action", "target", "time", "tint")
        assertThat(summary).containsKey("trendPrev")
        val dailyOps = mapList(summary["dailyOps"])
        assertThat(dailyOps).hasSize(7)
        dailyOps.forEach { assertThat(it).containsKeys("date", "total", "failed") }
    }

    @Test
    fun dashboardCountsLoginsOnlyAndBucketsByWholeHour() {
        val headers = adminHeaders()
        val probe = "dash_${System.nanoTime()}"
        fun summary() = dataOf(restTemplate.getJson("/api/dashboard/summary", headers).body)
        fun online(summary: JsonMap) = (mapList(summary["stats"]).first { it["key"] == "online" }["value"] as Number).toLong()
        fun trend(summary: JsonMap) = (summary["trend"] as List<*>).map { (it as Number).toInt() }
        fun insertLog(event: String, time: String) = jdbcTemplate.update(
            "INSERT INTO sys_login_log (username, event_type, status, msg, login_time) VALUES (?, ?, 1, '统计测试', $time)",
            probe, event,
        )

        try {
            val before = summary()
            repeat(3) {
                insertLog("LOGIN", "LOCALTIMESTAMP")
                insertLog("LOGOUT", "LOCALTIMESTAMP")
            }
            // 昨天同一钟点的登录不属于当前小时
            insertLog("LOGIN", "date_trunc('hour', LOCALTIMESTAMP) - INTERVAL '24 hours' + INTERVAL '59 minutes'")

            val loggedOut = summary()
            assertThat(online(loggedOut)).isEqualTo(online(before))
            assertThat(trend(loggedOut).last()).isEqualTo(trend(before).last() + 3)
            assertThat(trend(loggedOut).dropLast(1)).isEqualTo(trend(before).dropLast(1))

            repeat(2) { insertLog("LOGIN", "LOCALTIMESTAMP") }
            assertThat(online(summary())).isEqualTo(online(before) + 1)
        } finally {
            jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = ?", probe)
        }
    }

    private fun adminHeaders() = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
