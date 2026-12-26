package com.scaffold.admin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.PortMapping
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
import org.springframework.jdbc.core.JdbcTemplate
import java.io.BufferedReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/** 远程桌面管理：配置存数据库，启停、重建、接入和实时状态。容器由 [FakeContainerEngine] 模拟。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DesktopApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var engine: FakeContainerEngine

    @Autowired
    private lateinit var objectMapper: ObjectMapper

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
        jdbcTemplate.update("DELETE FROM desktop_instance")
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (SELECT id FROM sys_role WHERE role_code LIKE 'desk_%')")
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN (SELECT id FROM sys_user WHERE username LIKE 'desk_%')")
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'desk_%'")
        jdbcTemplate.update("DELETE FROM sys_role WHERE role_code LIKE 'desk_%'")
    }

    // ── 配置 ──

    @Test
    fun createFillsInSafeDefaultsAndNeverListsPasswords() {
        val id = create("name" to "设计组", "proxyPassword" to "upstream-secret", "proxyUsername" to "u")

        val row = row(id)
        assertThat(row).containsEntry("name", "设计组").containsEntry("image", "goldcage-desktop:3").containsEntry("httpPort", 3100)
            .containsEntry("lanAccess", false).containsEntry("hostAccess", false).containsEntry("proxyPasswordSet", true)
        assertThat(row["hostname"] as String).matches("[a-z]+-[a-z]+")
        assertThat(row["homeSource"] as String).startsWith("desktop_config_")
        assertThat(row.keys).noneMatch { it.contains("password", ignoreCase = true) && it != "proxyPasswordSet" }
        assertThat(row.toString()).doesNotContain("upstream-secret")
        assertThat(statusOf(id)).isEqualTo("not_created")
        assertThat(engine.containers).isEmpty()

        val connection = dataOf(post("/api/desktop/instances/$id/connection").body)
        assertThat(connection["loginPassword"] as String).hasSize(24)
        assertThat(connection).containsEntry("loginUser", "desktop").containsEntry("httpPort", 3100)

        // 第二台自动避开已分配的端口
        assertThat(row(create("name" to "研发组"))).containsEntry("httpPort", 3101)
    }

    @Test
    fun conflictingOrInvalidConfigurationIsRejected() {
        val id = create("name" to "甲", "httpPort" to 3200, "httpsPort" to 3201)

        assertRejected(body("name" to "甲"), "名称已存在")
        assertRejected(body("name" to "乙", "httpPort" to 3201), "端口 3201 已分配给「甲」")
        assertRejected(body("name" to "乙", "homeSource" to row(id)["homeSource"]), "不能共用")
        assertRejected(body("name" to "乙", "image" to "nginx:latest"), "没有桌面镜像 nginx:latest")
        assertRejected(body("name" to "乙", "homeSource" to "/var/run/docker.sock"), "不能使用系统目录")
        assertRejected(body("name" to "乙", "loginPassword" to "short"), "登录密码")
        assertRejected(body(), "名称不能为空")
        assertThat(count()).isEqualTo(1)
    }

    @Test
    fun deletedNamesAndPortsCanBeUsedAgain() {
        val id = create("name" to "临时", "httpPort" to 3300)
        remove(id)
        awaitGone(id)

        // 内容完全相同会被防重复提交拦下，所以带上备注
        assertThat(create("name" to "临时", "httpPort" to 3300, "remark" to "重建")).isNotEqualTo(id)
    }

    // ── 启动、停止、重启 ──

    @Test
    fun lifecycleReusesContainersUntilConfigurationChanges() {
        val id = create("name" to "生命周期", "start" to true)
        await(id, "running")
        val first = managed()
        assertThat(first.map { it.name.substringAfterLast('-') }).containsExactlyInAnyOrder("gateway", "desktop")
        assertThat(engine.networks).hasSize(1)

        operate(id, "stop")
        await(id, "stopped")
        operate(id, "start")
        await(id, "running")
        assertThat(managed().map { it.id }).containsExactlyInAnyOrderElementsOf(first.map { it.id })

        // 只改备注不影响容器；改内存需要重启后重建
        update(id, "remark" to "备注")
        assertThat(runtime(id)).containsEntry("pendingRestart", false)
        update(id, "memoryMb" to 8192)
        assertThat(runtime(id)).containsEntry("pendingRestart", true).containsEntry("status", "running")

        operate(id, "restart")
        await(id, "running")
        val second = managed()
        assertThat(second.map { it.id }).doesNotContainAnyElementsOf(first.map { it.id })
        val desktop = second.single { it.name.endsWith("desktop") }
        assertThat(desktop.memoryBytes).isEqualTo(8192L shl 20)
        assertThat(desktop.mounts).isEqualTo(first.single { it.name.endsWith("desktop") }.mounts)
        assertThat(runtime(id)).containsEntry("pendingRestart", false)
    }

    @Test
    fun removalKeepsVolumesUnlessAsked() {
        val kept = create("name" to "保留数据", "start" to true)
        await(kept, "running")
        remove(kept)
        awaitGone(kept)
        assertThat(engine.containers).isEmpty()
        assertThat(engine.networks).isEmpty()
        assertThat(engine.removedVolumes).isEmpty()

        // 宿主机目录始终保留，只删数据卷
        val wiped = create("name" to "清除数据", "codeSource" to "D:/work/code", "start" to true)
        await(wiped, "running")
        remove(wiped, "DATA")
        awaitGone(wiped)
        assertThat(engine.removedVolumes).hasSize(4).allMatch { it.startsWith("desktop_") }
    }

    @Test
    fun volumesSharedWithOtherDesktopsSurviveRemoval() {
        create("name" to "共用者", "codeSource" to "team_code")
        val id = create("name" to "清除", "codeSource" to "team_code", "start" to true)
        await(id, "running")

        remove(id, "DATA")
        awaitGone(id)
        assertThat(engine.removedVolumes).hasSize(4).doesNotContain("team_code")
    }

    @Test
    fun savingTellsWhetherARestartIsNeeded() {
        val id = create("name" to "改名", "start" to true)
        await(id, "running")

        assertThat(update(id, "name" to "新名字", "remark" to "只改说明")).isFalse()
        assertThat(update(id, "memoryMb" to 8192)).isTrue()
    }

    // ── 备份与恢复 ──

    @Test
    fun backupRestoresDataAndLeavesTheDesktopRunning() {
        val id = create("name" to "备份", "codeSource" to "D:/work/code", "start" to true)
        await(id, "running")
        val home = row(id)["homeSource"] as String
        jdbcTemplate.update("UPDATE desktop_instance SET keyring_password = 'first-keyring' WHERE id = ?", id)
        engine.volumes[home] = "登录状态 v1"

        post("/api/desktop/instances/$id/backup", mapOf("remark" to "升级前"))
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        val backup = backups().single()
        assertThat(backup).containsEntry("desktopName", "备份").containsEntry("remark", "升级前").containsEntry("operator", "admin")
        // 宿主机目录不在备份范围内
        assertThat(backup["targets"] as List<*>).containsExactly("用户数据", "技能目录", "共享桌面目录", "下载目录")
        assertThat(backup.toString()).doesNotContain("first-keyring")
        assertThat(engine.helpers).isEmpty()

        engine.volumes[home] = "登录状态 v2"
        jdbcTemplate.update("UPDATE desktop_instance SET keyring_password = 'second-keyring' WHERE id = ?", id)
        assertThat(restore(id, backup).statusCode).isEqualTo(HttpStatus.OK)
        awaitUntil { engine.volumes[home] == "登录状态 v1" && statusOf(id) == "running" }
        assertThat(engine.specs[managed().single { it.name.endsWith("desktop") }.id]!!.files.single().content).isEqualTo("first-keyring")

        // 桌面连同数据删除后，备份仍在，可以恢复到新的桌面
        remove(id, "DATA")
        awaitGone(id)
        val fresh = create("name" to "新电脑")
        assertThat(restore(fresh, backups().single()).statusCode).isEqualTo(HttpStatus.OK)
        val target = row(fresh)["homeSource"] as String
        awaitUntil { engine.volumes[target] == "登录状态 v1" && statusOf(fresh) == "not_created" }

        val removed = restTemplate.exchangeJson("/api/desktop/backups/${backup["key"]}", HttpMethod.DELETE, null, admin)
        assertThat(removed.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(backups()).isEmpty()
        assertThat(restore(fresh, backup).body!!["message"]).isEqualTo("备份不存在或已删除")
    }

    @Test
    fun failedBackupLeavesNothingBehindAndRestartsTheDesktop() {
        val id = create("name" to "备份失败", "start" to true)
        await(id, "running")
        engine.beforeArchive = { throw com.scaffold.modules.desktop.engine.EngineException("读取 /config 失败") }

        post("/api/desktop/instances/$id/backup")
        awaitUntil { runtime(id)["error"] != null }
        assertThat(runtime(id)["error"] as String).startsWith("备份失败：读取 /config 失败")
        assertThat(statusOf(id)).isEqualTo("running")
        assertThat(backups()).isEmpty()
        assertThat(backupDirectory.toFile().list()).isEmpty()
        assertThat(engine.helpers).isEmpty()
    }

    @Test
    fun damagedBackupIsRefusedBeforeAnythingIsTouched() {
        val id = create("name" to "损坏", "start" to true)
        await(id, "running")
        val home = row(id)["homeSource"] as String
        engine.volumes[home] = "备份时"
        post("/api/desktop/instances/$id/backup")
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        engine.volumes[home] = "现在"
        val startedAt = runtime(id)["startedAt"]
        val file = backupDirectory.resolve(backups().single()["key"] as String).resolve("config.tar.gz")
        Files.write(file, Files.readAllBytes(file).copyOf(12))

        restore(id, backups().single())
        awaitUntil { runtime(id)["error"] != null }
        assertThat(runtime(id)["error"] as String).contains("损坏", "没有改动")
        assertThat(runtime(id)).containsEntry("status", "running").containsEntry("startedAt", startedAt)
        assertThat(engine.volumes[home]).isEqualTo("现在")
    }

    @Test
    fun stoppingInterruptsABackupAndKeepsTheDesktopStopped() {
        val id = create("name" to "打断备份", "start" to true)
        await(id, "running")
        engine.beforeArchive = { Thread.sleep(300) }

        post("/api/desktop/instances/$id/backup")
        await(id, "backing_up")
        operate(id, "stop")
        await(id, "stopped")
        assertThat(runtime(id)["error"]).isNull()
        assertThat(backups()).isEmpty()
        assertThat(engine.containers.values).noneMatch { it.running }
    }

    @Test
    fun restoreRefusesToOverwriteVolumesOfOtherDesktops() {
        val id = create("name" to "甲", "codeSource" to "team_code", "start" to true)
        await(id, "running")
        post("/api/desktop/instances/$id/backup")
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        create("name" to "乙", "codeSource" to "team_code")

        assertThat(restore(id, backups().single()).body!!["message"] as String).contains("team_code", "「乙」")
        assertThat(restore(id, mapOf("key" to "../../etc")).body!!["message"]).isEqualTo("备份不存在或已删除")
        val never = create("name" to "没启动过")
        assertThat(post("/api/desktop/instances/$never/backup").body!!["message"] as String).contains("没有启动过")
    }

    @Test
    fun desktopIsRestartedWhenItsGatewayCameBackAlone() {
        val id = create("name" to "断网", "start" to true)
        await(id, "running")
        val gateway = managed().single { it.name.endsWith("gateway") }
        val before = managed().single { it.name.endsWith("desktop") }.startedAt
        engine.put(gateway.copy(startedAt = Instant.now().plusSeconds(1)))
        awaitUntil { managed().single { it.name.endsWith("desktop") }.startedAt != before }
        await(id, "running")
    }

    @Test
    fun stopInterruptsAStartThatIsStillWaiting() {
        engine.healthAfterStart = "starting"
        val id = create("name" to "启动中", "start" to true)
        await(id, "starting")

        val again = post("/api/desktop/instances/$id/start")
        assertThat(again.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(again.body!!["message"] as String).contains("正在启动")

        operate(id, "stop")
        await(id, "stopped")
        assertThat(runtime(id)["error"]).isNull()
        assertThat(engine.containers.values).noneMatch { it.running }
    }

    @Test
    fun failuresAreRecordedAndClearedByTheNextSuccess() {
        engine.createFailure = "端口 3100 已被其他程序占用，请换一个端口"
        val id = create("name" to "失败", "start" to true)
        awaitUntil { runtime(id)["error"] != null }
        assertThat(runtime(id)["error"] as String).contains("启动失败").contains("3100")
        assertThat(runtime(id)).containsEntry("status", "not_created")
        assertThat(engine.containers).isEmpty()

        engine.createFailure = null
        operate(id, "start")
        await(id, "running")
        assertThat(runtime(id)["error"]).isNull()
    }

    @Test
    fun desktopsWithoutLoginProtectionAreStopped() {
        engine.loginStatus = "200"
        val id = create("name" to "未保护", "start" to true)

        awaitUntil { runtime(id)["error"] != null }
        assertThat(runtime(id)["error"] as String).contains("没有要求登录")
        assertThat(engine.containers.values.single { it.name.endsWith("desktop") }.running).isFalse()
    }

    @Test
    fun changesMadeOutsideTheSystemAreVisible() {
        val id = create("name" to "外部变化", "start" to true)
        await(id, "running")

        engine.stop(managed().single { it.name.endsWith("desktop") }.id, Duration.ZERO)
        await(id, "error")

        managed().forEach { engine.remove(it.id) }
        await(id, "not_created")
    }

    @Test
    fun listStaysUsableWhenTheEngineIsDown() {
        val id = create("name" to "引擎离线")
        engine.available = false

        Thread.sleep(1100)
        assertThat(statusOf(id)).isEqualTo("unknown")
        val snapshot = dataOf(restTemplate.getJson("/api/desktop/runtime", admin).body)
        assertThat((snapshot["engine"] as Map<*, *>)["available"]).isEqualTo(false)
        operate(id, "start")
        awaitUntil { runtime(id)["error"] != null }
    }

    // ── 查询、日志、画面 ──

    @Test
    fun filtersByLiveStatusAndExports() {
        val running = create("name" to "在线", "start" to true)
        create("name" to "离线")
        await(running, "running")

        assertThat(list("status=running").map { it["name"] }).containsExactly("在线")
        assertThat(list("status=not_created").map { it["name"] }).containsExactly("离线")
        assertThat(list("status=error")).isEmpty()
        assertThat(list("keyword=在线").map { it["name"] }).containsExactly("在线")
        assertThat(list("sortField=name&sortOrder=asc")).hasSize(2)

        val sheet = restTemplate.getSheet("/api/desktop/instances/export", admin)
        assertThat(sheet.first()).startsWith("桌面名称", "状态")
        assertThat(sheet.drop(1).associate { it[0] to it[1] }).isEqualTo(mapOf("在线" to "运行中", "离线" to "未创建"))
    }

    @Test
    fun logsScreenAndNetworkCheckReadFromTheContainers() {
        val id = create("name" to "观察", "start" to true)
        await(id, "running")

        val logs = restTemplate.getJson("/api/desktop/instances/$id/logs?target=gateway", admin).body!!["data"] as String
        assertThat(logs).contains("测试日志").contains("gateway")
        assertThat(restTemplate.getJson("/api/desktop/instances/$id/logs?target=other", admin).statusCode).isEqualTo(HttpStatus.BAD_REQUEST)

        val screen = restTemplate.exchange("/api/desktop/instances/$id/screen", HttpMethod.GET, HttpEntity<Any>(admin), ByteArray::class.java)
        assertThat(screen.headers.contentType).isEqualTo(MediaType.IMAGE_JPEG)
        assertThat(screen.body!!.take(2)).containsExactly(0xFF.toByte(), 0xD8.toByte())

        assertThat(dataOf(post("/api/desktop/instances/$id/network-check").body)).containsEntry("online", true).containsEntry("latencyMs", 120)
    }

    // ── 接入已有桌面 ──

    @Test
    fun existingComposeDesktopsAreAdoptedWithoutTouchingThem() {
        putComposeDesktop()
        val candidate = listDataOf(restTemplate.getJson("/api/desktop/adoption", admin).body).single()
        assertThat(candidate).containsEntry("project", "legacy").containsEntry("httpPort", 3000).containsEntry("lanAccess", true)

        val before = engine.containers.toMap()
        val id = (dataOf(post("/api/desktop/adoption", mapOf("project" to "legacy", "name" to "原来的桌面")).body)["id"] as Number).toLong()

        assertThat(engine.containers).isEqualTo(before)
        assertThat(row(id)).containsEntry("hostname", "nina-desktop").containsEntry("httpsPort", 3001).containsEntry("proxyPort", 17890)
            .containsEntry("homeSource", "desktop_config").containsEntry("memoryMb", 16384).containsEntry("microphone", true).containsEntry("hostAccess", true)
        assertThat(dataOf(post("/api/desktop/instances/$id/connection").body)).containsEntry("loginPassword", "legacy-password-0001")
        assertThat(runtime(id)).containsEntry("status", "running").containsEntry("pendingRestart", false)
        assertThat(listDataOf(restTemplate.getJson("/api/desktop/adoption", admin).body)).isEmpty()

        // 改配置并重启后按数据库重建，数据卷、端口和钥匙环口令都沿用
        update(id, "memoryMb" to 8192)
        operate(id, "restart")
        await(id, "running")
        assertThat(engine.containers.keys).doesNotContainAnyElementsOf(before.keys)
        val desktop = managed().single { it.name.endsWith("desktop") }
        assertThat(desktop.mounts["/config"]).isEqualTo("desktop_config")
        assertThat(engine.specs[desktop.id]!!.files.single().content).isEqualTo("legacy-keyring")
        assertThat(managed().single { it.name.endsWith("gateway") }.ports[3000]).isEqualTo(PortMapping("0.0.0.0", 3000))
        assertThat(row(id)["composeProject"]).isNull()
    }

    /** 桌面镜像自带 Compose 标签，新建的桌面会继承；操作接入的桌面时不能认错成它们。 */
    @Test
    fun adoptedDesktopsAreNotConfusedWithManagedOnesSharingTheImage() {
        val others = (1..4).map { create("name" to "新建 $it", "start" to true) }
        others.forEach { await(it, "running") }
        putComposeDesktop()

        assertThat(listDataOf(restTemplate.getJson("/api/desktop/adoption", admin).body).single()).containsEntry("project", "legacy")
        val id = (dataOf(post("/api/desktop/adoption", mapOf("project" to "legacy", "name" to "接入的桌面")).body)["id"] as Number).toLong()
        assertThat(row(id)).containsEntry("memoryMb", 16384).containsEntry("homeSource", "desktop_config")

        operate(id, "stop")
        await(id, "stopped")
        assertThat(engine.containers["legacy-desktop"]!!.running).isFalse()
        assertThat(managed()).hasSize(8).allMatch { it.running }

        remove(id)
        awaitGone(id)
        assertThat(engine.containers.keys).doesNotContain("legacy-desktop", "legacy-net")
        assertThat(managed()).hasSize(8).allMatch { it.running }
    }

    @Test
    fun adoptedDesktopsCanBeReleasedWithTheirContainersRunning() {
        putComposeDesktop()
        val id = (dataOf(post("/api/desktop/adoption", mapOf("project" to "legacy")).body)["id"] as Number).toLong()

        remove(id, "RECORD")
        awaitGone(id)
        assertThat(engine.containers.values).hasSize(2).allMatch { it.running }

        val own = create("name" to "自建")
        val refused = restTemplate.exchangeJson("/api/desktop/instances/$own?scope=RECORD", HttpMethod.DELETE, null, admin)
        assertThat(refused.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
    }

    // ── 实时推送 ──

    @Test
    fun streamPushesChangesAsTheyHappen() {
        val id = create("name" to "实时", "start" to true)
        await(id, "running")

        openStream(admin.getFirst(HttpHeaders.AUTHORIZATION)!!).use { reader ->
            val first = nextSnapshot(reader) { instance(it, id)?.path("usage")?.path("cpuCores")?.asDouble() == 2.0 }
            assertThat(first.at("/engine/available").asBoolean()).isTrue()
            assertThat(instance(first, id)!!.at("/usage/cpuPercent").asDouble()).isEqualTo(25.0)
            assertThat(instance(first, id)!!.at("/usage/rxRate").asDouble()).isEqualTo(2048.0)

            operate(id, "stop")
            nextSnapshot(reader) { instance(it, id)?.path("status")?.asText() == "stopped" }
        }
    }

    @Test
    fun streamRequiresLogin() {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/api/desktop/runtime/stream")).build()
        assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401)
    }

    // ── 权限 ──

    @Test
    fun everyEndpointRequiresItsPermission() {
        val id = create("name" to "权限")
        val outsider = userWith("desk_none", "ALL")
        val calls = listOf(
            HttpMethod.GET to "/instances", HttpMethod.GET to "/instances/export", HttpMethod.GET to "/instances/options", HttpMethod.POST to "/instances",
            HttpMethod.PUT to "/instances/$id", HttpMethod.DELETE to "/instances/$id", HttpMethod.POST to "/instances/$id/start",
            HttpMethod.POST to "/instances/$id/stop", HttpMethod.POST to "/instances/$id/restart", HttpMethod.POST to "/instances/$id/connection",
            HttpMethod.POST to "/instances/$id/network-check", HttpMethod.GET to "/instances/$id/logs", HttpMethod.GET to "/instances/$id/screen",
            HttpMethod.GET to "/runtime", HttpMethod.GET to "/runtime/stream", HttpMethod.GET to "/notice", HttpMethod.GET to "/adoption", HttpMethod.POST to "/adoption",
            HttpMethod.POST to "/instances/$id/backup", HttpMethod.POST to "/instances/$id/restore", HttpMethod.GET to "/backups", HttpMethod.DELETE to "/backups/x",
        )
        for ((method, path) in calls) {
            val body = if (method == HttpMethod.POST || method == HttpMethod.PUT) emptyMap<String, Any>() else null
            assertThat(restTemplate.exchangeJson("/api/desktop$path", method, body, outsider).statusCode).describedAs("$method $path").isEqualTo(HttpStatus.FORBIDDEN)
        }
        assertThat(count()).isEqualTo(1)
    }

    @Test
    fun dataScopeHidesDesktopsOfOthers() {
        val foreign = create("name" to "管理员的")
        val member = userWith("desk_self", "SELF", "desktop:instance:list", "desktop:instance:add", "desktop:instance:edit", "desktop:instance:operate", "desktop:instance:connect", "desktop:instance:remove", "desktop:instance:backup")
        val own = idOf(restTemplate.exchangeJson("/api/desktop/instances", HttpMethod.POST, body("name" to "自己的"), member).body)

        assertThat(rowsOf(dataOf(restTemplate.getJson("/api/desktop/instances", member).body)).map { idIn(it) }).containsExactly(own)
        assertThat(mapList(dataOf(restTemplate.getJson("/api/desktop/runtime", member).body)["instances"]).map { idIn(it) }).containsExactly(own)
        for ((method, path) in listOf(HttpMethod.PUT to "", HttpMethod.DELETE to "", HttpMethod.POST to "/start", HttpMethod.POST to "/connection")) {
            val response = restTemplate.exchangeJson("/api/desktop/instances/$foreign$path", method, emptyMap<String, Any>(), member)
            assertThat(response.body!!["message"]).describedAs("$method $path").isEqualTo("桌面不存在或已删除")
        }
        operate(foreign, "start")
        await(foreign, "running")
        post("/api/desktop/instances/$foreign/backup")
        awaitUntil { backups().size == 1 && statusOf(foreign) == "running" }
        assertThat(listDataOf(restTemplate.getJson("/api/desktop/backups", member).body)).isEmpty()
        val stolen = restTemplate.exchangeJson("/api/desktop/instances/$own/restore", HttpMethod.POST, mapOf("backup" to backups().single()["key"]), member)
        assertThat(stolen.body!!["message"]).isEqualTo("备份不存在或已删除")
        openStream(member.getFirst(HttpHeaders.AUTHORIZATION)!!).use { reader ->
            assertThat(nextSnapshot(reader) { true }["instances"].map { it["id"].asLong() }).containsExactly(own)
        }
    }

    @Test
    fun operationLogMasksPasswords() {
        create("name" to "日志打码", "loginPassword" to "very-secret-password-1", "proxyPassword" to "very-secret-proxy")

        val logged = jdbcTemplate.queryForList("SELECT request_params FROM sys_oper_log WHERE module = '远程桌面管理' ORDER BY id DESC LIMIT 1", String::class.java).single()
        assertThat(logged).contains("日志打码").doesNotContain("very-secret")
    }

    @Test
    fun menuIsDeliveredRightAfterTheDashboard() {
        val routes = mapList(dataOf(restTemplate.getJson("/api/auth/routes", admin).body)["routes"])

        assertThat(routes.map { it["path"] }.take(2)).containsExactly("/dashboard", "/desktop")
        assertThat(routes[1]).containsEntry("component", "desktop/instance/index").containsEntry("name", "远程桌面管理")
    }

    // ── 辅助 ──

    private fun body(vararg fields: Pair<String, Any?>): Map<String, Any?> = mapOf(*fields)

    private fun post(path: String, body: Any = emptyMap<String, Any>()) = restTemplate.exchangeJson(path, HttpMethod.POST, body, admin)

    private fun create(vararg fields: Pair<String, Any?>): Long {
        val response = post("/api/desktop/instances", body(*fields))
        assertThat(response.statusCode).describedAs("${response.body}").isEqualTo(HttpStatus.OK)
        return idOf(response.body)
    }

    private fun assertRejected(body: Map<String, Any?>, message: String) {
        val response = post("/api/desktop/instances", body)
        assertThat(response.statusCode).describedAs(message).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body!!["message"] as String).contains(message)
    }

    /** 返回新配置是否要重启才生效。 */
    private fun update(id: Long, vararg fields: Pair<String, Any?>): Boolean {
        val response = restTemplate.exchangeJson("/api/desktop/instances/$id", HttpMethod.PUT, body(*fields), admin)
        assertThat(response.statusCode).describedAs("${response.body}").isEqualTo(HttpStatus.OK)
        return dataOf(response.body)["restartRequired"] as Boolean
    }

    private fun backups(): List<JsonMap> = listDataOf(restTemplate.getJson("/api/desktop/backups", admin).body)

    private fun restore(id: Long, backup: Map<String, Any?>) = post("/api/desktop/instances/$id/restore", mapOf("backup" to backup["key"]))

    private fun operate(id: Long, action: String) {
        val response = post("/api/desktop/instances/$id/$action")
        assertThat(response.statusCode).describedAs("$action ${response.body}").isEqualTo(HttpStatus.OK)
    }

    private fun remove(id: Long, scope: String = "CONTAINER") {
        val response = restTemplate.exchangeJson("/api/desktop/instances/$id?scope=$scope", HttpMethod.DELETE, null, admin)
        assertThat(response.statusCode).describedAs("${response.body}").isEqualTo(HttpStatus.OK)
    }

    private fun idIn(row: JsonMap): Long = (row["id"] as Number).toLong()

    private fun list(query: String): List<JsonMap> = rowsOf(dataOf(restTemplate.getJson("/api/desktop/instances?$query", admin).body))

    private fun row(id: Long): JsonMap = list("pageSize=100").single { idIn(it) == id }

    private fun statusOf(id: Long): Any? = runtime(id)["status"]

    private fun runtime(id: Long): JsonMap =
        mapList(dataOf(restTemplate.getJson("/api/desktop/runtime", admin).body)["instances"]).single { idIn(it) == id }

    private fun count(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM desktop_instance WHERE deleted = 0", Int::class.java)!!

    private fun managed(): List<ContainerSnapshot> = engine.list(mapOf("goldcage.desktop.key" to null))

    private fun await(id: Long, status: String) = awaitUntil { statusOf(id) == status }

    private fun awaitGone(id: Long) = awaitUntil {
        jdbcTemplate.queryForObject("SELECT deleted FROM desktop_instance WHERE id = ?", Int::class.java, id) == 1
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition()) {
            assertThat(System.nanoTime()).describedAs("等待超时").isLessThan(deadline)
            Thread.sleep(50)
        }
    }

    private fun openStream(authorization: String): BufferedReader {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/api/desktop/runtime/stream")).header("Authorization", authorization).build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofInputStream())
        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.headers().firstValue("content-type").get()).startsWith("text/event-stream")
        assertThat(response.headers().firstValue("x-accel-buffering")).hasValue("no")
        return response.body().bufferedReader()
    }

    private fun nextSnapshot(reader: BufferedReader, matches: (JsonNode) -> Boolean): JsonNode {
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (System.nanoTime() < deadline) {
            val line = reader.readLine() ?: break
            if (!line.startsWith("data:")) continue
            val node = objectMapper.readTree(line.removePrefix("data:"))
            if (matches(node)) return node
        }
        throw AssertionError("没有收到符合条件的推送")
    }

    private fun instance(snapshot: JsonNode, id: Long): JsonNode? = snapshot["instances"].firstOrNull { it["id"].asLong() == id }

    private fun putComposeDesktop() {
        val labels = { service: String ->
            mapOf(
                "com.docker.compose.project" to "legacy", "com.docker.compose.service" to service, "com.docker.compose.oneoff" to "False",
                "org.opencontainers.image.title" to if (service == "desktop") "GoldCage" else "sing-box",
            )
        }
        val started = Instant.now().minusSeconds(60)
        engine.put(
            ContainerSnapshot(
                id = "legacy-net", name = "legacy-net-1", image = "sing-box", imageId = "sha256:gateway", state = "running", health = "healthy", startedAt = started,
                hostname = "nina-desktop", labels = labels("net"), ports = mapOf(3000 to PortMapping("0.0.0.0", 3000), 3001 to PortMapping("0.0.0.0", 3001)),
            )
        )
        engine.put(
            ContainerSnapshot(
                id = "legacy-desktop", name = "legacy-desktop-1", image = "goldcage-desktop:3", imageId = "sha256:desktop3", state = "running", health = "healthy",
                startedAt = started.plusSeconds(5), networkMode = "container:legacy-net", memoryBytes = 16L shl 30, labels = labels("desktop"),
                env = mapOf(
                    "CUSTOM_USER" to "desktop", "PASSWORD" to "legacy-password-0001", "TZ" to "America/New_York", "GDK_SCALE" to "1", "TITLE" to "Desktop",
                    "SELKIES_ALLOWED_ORIGINS" to "", "SELKIES_MICROPHONE_ON_START" to "demand",
                ),
                mounts = mapOf(
                    "/config" to "desktop_config", "/skills" to "legacy_scratch-skills", "/workspace/Desktop" to "legacy_scratch-desktop",
                    "/workspace/Downloads" to "legacy_scratch-downloads", "/workspace/code" to "legacy_scratch-code",
                ),
            )
        )
        engine.files["legacy-net:/etc/sing-box/config.json"] = """{"outbounds":[{"type":"socks","tag":"upstream-proxy","server":"host.docker.internal","server_port":17890}]}"""
        engine.files["legacy-desktop:/run/secrets/desktop_keyring"] = "legacy-keyring"
    }

    /** 建一个只有指定权限码的用户并登录；复用 admin 的密码摘要。 */
    private fun userWith(prefix: String, dataScope: String, vararg permissions: String): HttpHeaders {
        val name = "${prefix}_${System.nanoTime()}"
        val userId = jdbcTemplate.queryForObject(
            "INSERT INTO sys_user (username, password, nickname, dept_id, status) SELECT ?, password, '远程桌面测试', 6, 1 FROM sys_user WHERE username = 'admin' RETURNING id",
            Long::class.java, name,
        )!!
        val roleId = jdbcTemplate.queryForObject(
            "INSERT INTO sys_role (role_name, role_code, data_scope, sort, status) VALUES (?, ?, ?, 99, 1) RETURNING id", Long::class.java, name, name, dataScope,
        )!!
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", userId, roleId)
        for (permission in permissions) {
            jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id) SELECT ?, id FROM sys_menu WHERE permission = ?", roleId, permission)
        }
        return bearerHeaders(TestAuthClient.login(restTemplate, name, "admin123"))
    }
}
