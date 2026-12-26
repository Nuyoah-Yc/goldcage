package com.scaffold.admin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.modules.alert.service.AlertWatcher
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList

/** 故障告警：在内存版引擎里制造故障，逐次调用巡检并推进时间，核对记录和收到的通知。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AlertApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var engine: FakeContainerEngine

    @Autowired
    private lateinit var disk: FakeDiskProbe

    @Autowired
    private lateinit var watcher: AlertWatcher

    @Autowired
    private lateinit var redis: StringRedisTemplate

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    private val admin: HttpHeaders by lazy { bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123")) }
    /** 取后半秒：时间列会四舍五入到秒，这样最容易暴露差一秒的问题。 */
    private var now: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusMillis(900)

    private val messages = CopyOnWriteArrayList<JsonNode>()

    @Volatile
    private var receiverStatus = 200
    private val receiver = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            messages.add(objectMapper.readTree(exchange.requestBody.readAllBytes()))
            exchange.sendResponseHeaders(receiverStatus, -1)
            exchange.close()
        }
        start()
    }
    private val hook = "http://127.0.0.1:${receiver.address.port}/hook-private-token"

    @BeforeEach
    fun prepare() {
        clean()
        // 上一个测试留在内存里的计时，用一次正常的巡检清掉
        check(0)
    }

    @AfterEach
    fun finish() {
        receiver.stop(0)
        clean()
    }

    private fun clean() {
        engine.reset()
        // 三秒内提交相同内容会被拦下；机器快时，前一个测试新建过的同名桌面会让后一个测试失败
        redis.delete(redis.keys("repeat-submit:*"))
        disk.freeGb = 500.0
        jdbcTemplate.update("DELETE FROM desktop_instance")
        jdbcTemplate.update("DELETE FROM alert_record")
        jdbcTemplate.update("UPDATE alert_setting SET channel = 'none', url = NULL, secret = NULL, min_free_gb = 20, check_network = TRUE")
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'alert_%')")
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN (SELECT id FROM sys_user WHERE username LIKE 'alert_%')")
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'alert_%'")
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'alert_%'")
    }

    // ── 发生与恢复 ──

    @Test
    fun crashedDesktopIsRecordedPushedAndResolved() {
        useWebhook()
        val id = desktop("设计组")
        check(0)
        assertThat(alerts()).isEmpty()

        crash(id)
        check(0)
        check(60)
        assertThat(alerts()).describedAs("还没有持续足够久").isEmpty()
        check(40)

        val alert = alerts("state=open").single()
        assertThat(alert).containsEntry("kind", "desktop").containsEntry("title", "桌面异常").containsEntry("target", "设计组")
            .containsEntry("resolvedAt", null).containsEntry("noticeState", "sent")
        assertThat(alert["detail"].toString()).contains("桌面容器已退出")
        assertThat((alert["seconds"] as Number).toLong()).isLessThan(200)
        assertThat(messages.single()["text"].asText()).contains("告警", "桌面异常：设计组", "桌面容器已退出")
        assertThat(open()["count"]).isEqualTo(1)

        check(30)
        assertThat(messages).describedAs("同一个问题只通知一次").hasSize(1)

        operate(id, "restart")
        check(30)
        check(70)
        assertThat(alerts("state=open")).isEmpty()
        assertThat(alerts("state=resolved").single()["noticeState"]).isEqualTo("sent")
        assertThat(messages.last()["text"].asText()).contains("已恢复", "设计组")
        assertThat(messages).hasSize(2)
        assertThat(open()["count"]).isEqualTo(0)
    }

    /** 用户自己停止桌面不是故障。 */
    @Test
    fun desktopsStoppedOnPurposeAreNotReported() {
        val id = desktop("下班关机")
        operate(id, "stop", "stopped")
        check(0)
        check(120)
        assertThat(alerts()).isEmpty()
    }

    @Test
    fun failedOperationIsReportedUntilItSucceeds() {
        val id = create("启动失败")
        engine.createFailure = "磁盘已满"
        restTemplate.exchangeJson("/api/desktop/instances/$id/start", HttpMethod.POST, null, admin)
        awaitUntil { runtime(id)["error"] != null }
        check(0)
        check(100)
        assertThat(alerts("state=open").single()["detail"].toString()).contains("启动失败", "磁盘已满")

        engine.createFailure = null
        operate(id, "start")
        check(0)
        check(70)
        assertThat(alerts("state=open")).isEmpty()
    }

    /** 连不上 Docker 时只报这一件事；桌面原来的告警不能因为看不到就算恢复。 */
    @Test
    fun dockerOutageDoesNotHideOrMultiplyDesktopAlerts() {
        val id = desktop("一号")
        desktop("二号")
        crash(id)
        check(0)
        check(100)
        assertThat(kinds()).containsExactly("desktop")

        engine.available = false
        repeat(5) { check(60) }
        assertThat(kinds()).containsExactlyInAnyOrder("desktop", "engine")

        engine.available = true
        check(0)
        check(70)
        assertThat(kinds()).containsExactly("desktop")
    }

    @Test
    fun brokenUpstreamIsReportedAndRefreshesTheCardWarning() {
        val id = desktop("要上网")
        check(0)
        assertThat(runtime(id)["warning"]).isNull()

        engine.networkStatus = "000 8.0"
        check(60)
        assertThat(runtime(id)["warning"]).describedAs("平时五分钟检测一次").isNull()
        check(300)
        check(100)
        val alert = alerts("state=open").single()
        assertThat(alert).containsEntry("kind", "offline").containsEntry("target", "要上网")
        assertThat(alert["detail"].toString()).contains("请检查上游代理 host.docker.internal:7890")
        assertThat(runtime(id)["warning"].toString()).contains("无法上网")

        engine.networkStatus = "204 0.1"
        check(30)
        check(70)
        assertThat(alerts("state=open")).isEmpty()
        assertThat(runtime(id)["warning"]).isNull()

        engine.networkStatus = "000 8.0"
        setting("checkNetwork" to false)
        check(600)
        check(100)
        assertThat(alerts("state=open")).describedAs("关闭检测后不再告警").isEmpty()
    }

    @Test
    fun missingEntryIsOneAlertForAllDesktops() {
        desktop("甲")
        desktop("乙")
        engine.entry = null
        check(0)
        check(100)
        val alert = alerts("state=open").single()
        assertThat(alert).containsEntry("kind", "entry").containsEntry("desktopId", null)
        assertThat(alert["detail"].toString()).contains("「甲」", "「乙」")
    }

    @Test
    fun diskAlertNeedsSomeMarginToClear() {
        disk.freeGb = 12.0
        check(0)
        check(100)
        assertThat(alerts("state=open").single()["detail"].toString()).contains("只剩 12.0 GB", "20 GB")

        disk.freeGb = 21.0
        check(60)
        check(100)
        assertThat(alerts("state=open").single()["detail"].toString()).describedAs("刚过线不算恢复，原因更新为最新的").contains("只剩 21.0 GB")

        disk.freeGb = 23.0
        check(0)
        check(70)
        assertThat(alerts("state=open")).isEmpty()
    }

    // ── 通知 ──

    @Test
    fun undeliveredNoticesAreRetriedWithGrowingDelays() {
        useWebhook()
        receiverStatus = 500
        disk.freeGb = 1.0
        check(0)
        check(100)
        assertThat(messages).hasSize(1)
        assertThat(alerts().single()).containsEntry("noticeState", "pending").containsEntry("noticeError", "自定义地址返回错误状态 500")
        check(20)
        assertThat(messages).describedAs("30 秒后才重试").hasSize(1)
        check(15)
        assertThat(messages).hasSize(2)
        check(40)
        assertThat(messages).describedAs("第二次要等 60 秒").hasSize(2)

        receiverStatus = 200
        check(30)
        assertThat(messages).hasSize(3)
        assertThat(alerts().single()).containsEntry("noticeState", "sent").containsEntry("noticeError", null)

        receiverStatus = 500
        disk.freeGb = 500.0
        check(0)
        check(70)
        repeat(15) { check(Duration.ofHours(5).seconds) }
        assertThat(messages).describedAs("恢复通知最多试 10 次").hasSize(13)
        assertThat(alerts().single()).containsEntry("noticeState", "failed")
    }

    @Test
    fun problemsFoundTogetherAreSentAsOneMessage() {
        useWebhook()
        val ids = listOf(desktop("甲"), desktop("乙"))
        ids.forEach(::crash)
        check(0)
        check(100)
        assertThat(messages.single()["text"].asText()).contains("桌面异常：甲", "桌面异常：乙")
        assertThat(messages.single()["alerts"]).hasSize(2)
    }

    /** 当时没有设置推送的，之后设置了也不补发，恢复时同样不发。 */
    @Test
    fun nothingIsSentForAlertsRaisedBeforePushWasConfigured() {
        disk.freeGb = 1.0
        check(0)
        check(100)
        assertThat(alerts().single()["noticeState"]).isEqualTo("none")
        useWebhook()
        disk.freeGb = 500.0
        check(30)
        check(70)
        assertThat(alerts("state=resolved")).hasSize(1)
        assertThat(messages).isEmpty()
    }

    // ── 设置 ──

    @Test
    fun addressAndSecretAreNeverReturnedOrLogged() {
        useWebhook()
        setting("secret" to "sign-private-secret")
        val saved = dataOf(restTemplate.getJson("/api/alerts/setting", admin).body)
        assertThat(saved).containsEntry("channel", "webhook").containsEntry("urlHint", "127.0.0.1/…oken").containsEntry("secretSet", true)
        assertThat(saved.toString()).doesNotContain("private")

        test("channel" to "webhook", "url" to hook).also { assertThat(it.first).isEqualTo(HttpStatus.OK) }
        assertThat(messages.single()["text"].asText()).contains("测试消息")
        val logged = jdbcTemplate.queryForList("SELECT request_params FROM sys_oper_log WHERE module = '故障告警' ORDER BY id DESC LIMIT 3", String::class.java)
        assertThat(logged).hasSize(3).allSatisfy { assertThat(it).doesNotContain("private") }

        // 留空表示沿用已保存的地址；换了推送方式必须重新填写，不能把原来的地址带过去
        test("minFreeGb" to 5).also { assertThat(it.first).isEqualTo(HttpStatus.OK) }
        assertThat(test("channel" to "feishu").second).isEqualTo("请填写飞书的推送地址")
        receiverStatus = 404
        assertThat(test("channel" to "webhook").second).isEqualTo("自定义地址返回错误状态 404")
        assertThat(dataOf(restTemplate.getJson("/api/alerts/setting", admin).body)).describedAs("测试不会保存").containsEntry("minFreeGb", 20)
    }

    @Test
    fun invalidSettingsAreRefused() {
        fun refused(vararg fields: Pair<String, Any?>): Any? {
            val response = restTemplate.exchangeJson("/api/alerts/setting", HttpMethod.PUT, mapOf(*fields), admin)
            assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
            return response.body!!["message"]
        }
        assertThat(refused("channel" to "webhook")).isEqualTo("请填写自定义地址的推送地址")
        assertThat(refused("channel" to "webhook", "url" to "file:///etc/passwd")).asString().contains("http://")
        assertThat(refused("channel" to "wecom", "url" to "https://qyapi.weixin.qq.com.evil.example/cgi-bin/webhook/send?key=1")).asString().contains("不是企业微信机器人的地址")
        assertThat(refused("channel" to "email")).asString().contains("不支持的推送方式")
        assertThat(refused("minFreeGb" to 0)).asString().contains("1 到 10000")
    }

    // ── 权限 ──

    @Test
    fun peopleOnlySeeAlertsWithinTheirScope() {
        crash(desktop("管理员的桌面"))
        disk.freeGb = 1.0
        check(0)
        check(100)
        assertThat(alerts()).hasSize(2)

        val viewer = userWith("alert:record:list")
        assertThat(rowsOf(dataOf(restTemplate.getJson("/api/alerts", viewer).body)).map { it["kind"] }).containsExactly("disk")
        assertThat(dataOf(restTemplate.getJson("/api/alerts/open", viewer).body)["count"]).isEqualTo(1)
        assertThat(restTemplate.getJson("/api/alerts/setting", viewer).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        val outsider = userWith()
        for (path in listOf("/api/alerts", "/api/alerts/open")) assertThat(restTemplate.getJson(path, outsider).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(restTemplate.exchangeJson("/api/alerts/setting", HttpMethod.PUT, emptyMap<String, Any>(), viewer).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(restTemplate.exchangeJson("/api/alerts/setting/test", HttpMethod.POST, emptyMap<String, Any>(), viewer).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    fun recordsCanBeFiltered() {
        crash(desktop("筛选用"))
        disk.freeGb = 1.0
        check(0)
        check(100)
        assertThat(alerts("kind=disk").single()["kind"]).isEqualTo("disk")
        assertThat(alerts("keyword=筛选").single()["kind"]).isEqualTo("desktop")
        assertThat(alerts("startDate=2020-01-01&endDate=2020-01-02")).isEmpty()
        assertThat(alerts("sortField=seconds&sortOrder=asc")).hasSize(2)
        assertThat(restTemplate.getJson("/api/alerts?state=x", admin).statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
    }

    // ── 工具 ──

    /** 过 [seconds] 秒后巡检一次。 */
    private fun check(seconds: Long) {
        now = now.plusSeconds(seconds)
        watcher.check(now)
    }

    private fun create(name: String): Long =
        idOf(restTemplate.exchangeJson("/api/desktop/instances", HttpMethod.POST, mapOf("name" to name), admin).body)

    private fun desktop(name: String): Long = create(name).also { operate(it, "start") }

    private fun operate(id: Long, action: String, expected: String = "running") {
        assertThat(restTemplate.exchangeJson("/api/desktop/instances/$id/$action", HttpMethod.POST, null, admin).statusCode).isEqualTo(HttpStatus.OK)
        // 操作结束时先更新状态再释放，等到不再有步骤说明才算完成
        awaitUntil { runtime(id).let { it["status"] == expected && it["step"] == null } }
    }

    private fun crash(id: Long) {
        val desktop = engine.containers.values.single { it.name.endsWith("-desktop") && it.labels["goldcage.desktop.key"] == keyOf(id) }
        engine.stop(desktop.id, Duration.ZERO)
    }

    private fun keyOf(id: Long): String = jdbcTemplate.queryForObject("SELECT instance_key FROM desktop_instance WHERE id = ?", String::class.java, id)!!

    @Suppress("UNCHECKED_CAST")
    private fun runtime(id: Long): JsonMap =
        mapList(dataOf(restTemplate.getJson("/api/desktop/runtime", admin).body)["instances"]).single { (it["id"] as Number).toLong() == id }

    private fun alerts(query: String = ""): List<JsonMap> = rowsOf(dataOf(restTemplate.getJson("/api/alerts?pageSize=50&$query", admin).body))

    private fun kinds(): List<Any?> = alerts("state=open").map { it["kind"] }

    private fun open(): JsonMap = dataOf(restTemplate.getJson("/api/alerts/open", admin).body)

    private fun setting(vararg fields: Pair<String, Any?>) {
        assertThat(restTemplate.exchangeJson("/api/alerts/setting", HttpMethod.PUT, mapOf(*fields), admin).statusCode).isEqualTo(HttpStatus.OK)
    }

    private fun useWebhook() = setting("channel" to "webhook", "url" to hook)

    private fun test(vararg fields: Pair<String, Any?>) =
        restTemplate.exchangeJson("/api/alerts/setting/test", HttpMethod.POST, mapOf(*fields), admin).let { it.statusCode to it.body!!["message"] }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition()) {
            assertThat(System.nanoTime()).describedAs("等待超时").isLessThan(deadline)
            Thread.sleep(50)
        }
    }

    private fun userWith(vararg permissions: String): HttpHeaders {
        val name = "alert_${System.nanoTime()}"
        val userId = jdbcTemplate.queryForObject(
            "INSERT INTO sys_user (username, password, nickname, dept_id, status) SELECT ?, password, '告警测试', 6, 1 FROM sys_user WHERE username = 'admin' RETURNING id",
            Long::class.java, name,
        )!!
        val roleId = jdbcTemplate.queryForObject(
            "INSERT INTO sys_role (role_name, role_code, data_scope, sort, status) VALUES (?, ?, 'SELF', 99, 1) RETURNING id", Long::class.java, name, name,
        )!!
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", userId, roleId)
        for (permission in permissions) {
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission = ?", roleId, permission)
        }
        return bearerHeaders(TestAuthClient.login(restTemplate, name, "admin123"))
    }
}
