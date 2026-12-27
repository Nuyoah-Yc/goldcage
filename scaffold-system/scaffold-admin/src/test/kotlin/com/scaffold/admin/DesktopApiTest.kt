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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
        assertThat(row).containsEntry("name", "设计组").containsEntry("lanAccess", false)
            .containsEntry("hostAccess", false).containsEntry("proxyPasswordSet", true)
        assertThat(row["hostname"] as String).matches("[a-z]+-[a-z]+")
        assertThat(row["dataVolume"] as String).startsWith("desktop_data_")
        assertThat(row.keys).noneMatch { it.contains("password", ignoreCase = true) && it != "proxyPasswordSet" }
        assertThat(row.toString()).doesNotContain("upstream-secret")
        assertThat(statusOf(id)).isEqualTo("not_created")
        assertThat(engine.containers).isEmpty()

        val connection = dataOf(post("/api/desktop/instances/$id/connection").body)
        assertThat(connection["loginPassword"] as String).hasSize(24)
        assertThat(connection).containsEntry("loginUser", "desktop")
        assertThat(connection["endpoint"]).isEqualTo(mapOf("path" to "/${row["instanceKey"]}/", "localPort" to 5444, "lanPort" to null))
    }

    @Test
    fun hardwareIsResolvedFromTheParameterOnRestart() {
        val key = "desktop.hardware.lab-test"
        fun config(cores: Int) = """
            {"cpuModel":"Example CPU","cpuCores":$cores,"threadsPerCore":2,
             "diskModel":"Example SSD","diskSizeGb":1024,"diskSerial":"SSD-123",
             "boardVendor":"Example","boardName":"Board 1","boardSerial":"MB-123","memoryMb":32768,
             "networkAdapters":["Lab Ethernet"],"gpuModels":["Lab GPU"],"monitors":["Lab Panel 1920x1080"]}
        """.trimIndent()
        for (invalid in listOf("lab-test", "bad/key")) {
            val result = post("/api/desktop/instances", body("name" to "无效配置", "hardwareKey" to invalid))
            assertThat(result.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        }

        val params = "/api/system/configs"
        val added = post(params, body("name" to "硬件测试", "key" to "Desktop.Hardware.Lab-Test", "value" to config(8)))
        assertThat(added.statusCode).isEqualTo(HttpStatus.OK)
        // 表单按这份列表选择；只给标识和名称，不带硬件内容
        assertThat(mapList(options()["hardware"])).contains(mapOf("key" to "lab-test", "name" to "硬件测试"), mapOf("key" to "office", "name" to "远程桌面-办公机硬件"))
        val path = "$params/${idOf(added.body)}"
        fun setProfile(value: String) = restTemplate.exchangeJson(path, HttpMethod.PUT, body("value" to value), admin).statusCode
        fun removeProfile() = restTemplate.exchangeJson(path, HttpMethod.DELETE, null, admin).statusCode
        try {
            val id = create("name" to "硬件配置", "hardwareKey" to " Lab-Test ", "cpuLimit" to 2, "memoryMb" to 4096, "start" to true)
            val logged = jdbcTemplate.queryForList("SELECT request_params FROM sys_oper_log WHERE module = '远程桌面管理' ORDER BY id DESC LIMIT 1", String::class.java).single()
            assertThat(logged).contains("hardwareKey").doesNotContain("Example CPU", "SSD-123", "MB-123")
            await(id, "running")
            val listed = row(id)
            assertThat(listed).containsEntry("hardwareKey", "lab-test").doesNotContainKey("hardware")
            assertThat(listed.toString()).doesNotContain("Example CPU", "SSD-123", "MB-123")
            val prefix = "goldcage-${listed["instanceKey"]}"
            fun spec(role: String) = engine.specs.getValue(managed().single { it.name == "$prefix-$role" }.id)
            fun hardware(role: String) = spec(role).files.singleOrNull { it.path == "/etc/goldcage/hardware.json" }
                ?.let { objectMapper.readTree(it.content) }

            assertThat(hardware("desktop")).isEqualTo(objectMapper.readTree(config(8)))
            assertThat(hardware("gateway")).isNull()
            assertThat(spec("desktop").env).containsEntry("GOLDCAGE_HARDWARE_FILE", "/etc/goldcage/hardware.json")
                .containsEntry("GOLDCAGE_HARDWARE_ROOT", "/run/goldcage-hardware")
            assertThat(spec("gateway").env).doesNotContainKeys("GOLDCAGE_HARDWARE_FILE", "GOLDCAGE_HARDWARE_ROOT")
            assertThat(update(id, "remark" to "保留标识")).isFalse()
            assertThat(update(id, "hardwareKey" to "lab-test")).isFalse()

            assertThat(removeProfile()).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(setProfile("invalid")).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(setProfile(config(4))).isEqualTo(HttpStatus.OK)
            awaitUntil { runtime(id)["pendingRestart"] == true }
            assertThat(hardware("desktop")!!.path("cpuCores").asInt()).isEqualTo(8)
            operate(id, "restart")
            await(id, "running")
            assertThat(hardware("desktop")!!.path("cpuCores").asInt()).isEqualTo(4)
            assertThat(spec("desktop").nanoCpus).isEqualTo(2_000_000_000L)
            assertThat(spec("desktop").memoryBytes).isEqualTo(4096L shl 20)

            // 一份参数损坏时，其他桌面仍可启动和查看，原桌面仍可解除关联。
            jdbcTemplate.update("UPDATE sys_config SET config_value = 'invalid' WHERE lower(config_key) = ?", key)
            val other = create("name" to "独立桌面", "start" to true)
            await(other, "running")
            assertThat(runtime(id)["error"] as String).contains("desktop.hardware.lab-test")
            assertThat(statusOf(id)).isEqualTo("running")
            assertThat(update(id, "hardwareKey" to "")).isTrue()
            operate(id, "restart")
            await(id, "running")
            assertThat(hardware("desktop")).isNull()
            assertThat(spec("desktop").env).doesNotContainKeys("GOLDCAGE_HARDWARE_FILE", "GOLDCAGE_HARDWARE_ROOT")
            assertThat(row(id)["hardwareKey"]).isNull()
            assertThat(removeProfile()).isEqualTo(HttpStatus.OK)
        } finally {
            jdbcTemplate.update("DELETE FROM sys_config WHERE lower(config_key) = ?", key)
        }
    }

    /** 镜像不支持硬件配置时，停掉的桌面起不来：不能保存标识，已有标识的桌面也不能为备份或恢复而停机。 */
    @Test
    fun desktopsKeepRunningWhenTheImageCannotApplyTheirHardware() {
        val id = create("name" to "镜像回退", "hardwareKey" to "office", "start" to true)
        val plain = create("name" to "没有标识", "start" to true)
        await(id, "running")
        await(plain, "running")
        post("/api/desktop/instances/$id/backup")
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        val before = managed().associate { it.id to it.startedAt }

        jdbcTemplate.update("UPDATE sys_config SET config_value = 'goldcage-desktop:2' WHERE config_key = 'desktop.image.default'")
        try {
            val refused = restTemplate.exchangeJson("/api/desktop/instances/$plain", HttpMethod.PUT, body("hardwareKey" to "office"), admin)
            assertThat(refused.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(refused.body!!["message"] as String).contains("当前镜像不支持硬件配置")
            assertThat(row(plain)["hardwareKey"]).isNull()
            // 已经保存的标识不影响修改其他配置
            update(id, "remark" to "照常保存")

            for ((action, request) in listOf<Pair<String, () -> Any>>("备份" to { post("/api/desktop/instances/$id/backup") }, "恢复" to { restore(id, backups().single()) })) {
                request()
                awaitUntil { (runtime(id)["error"] as String?)?.contains("${action}失败：当前镜像不支持硬件配置") == true }
                assertThat(statusOf(id)).isEqualTo("running")
            }
            assertThat(managed().associate { it.id to it.startedAt }).isEqualTo(before)
            assertThat(backups()).hasSize(1)
        } finally {
            jdbcTemplate.update("UPDATE sys_config SET config_value = 'goldcage-desktop:3' WHERE config_key = 'desktop.image.default'")
        }
    }

    // ── 统一入口 ──

    /** 全部桌面共用入口的端口，用路径区分；访问范围重启后才变，地址以正在运行的容器为准。 */
    @Test
    fun desktopsShareOneEntryAndPublishNoPorts() {
        val lan = create("name" to "局域网", "lanAccess" to true, "start" to true)
        val local = create("name" to "仅本机", "start" to true)
        await(lan, "running")
        await(local, "running")

        assertThat(managed()).hasSize(4).allMatch { it.ports.isEmpty() }
        assertThat(engine.entry!!.networks).containsAll(engine.networks).hasSize(3)
        assertThat(endpoint(lan)).isEqualTo(mapOf("path" to "/${row(lan)["instanceKey"]}/", "localPort" to 5444, "lanPort" to 5443))
        assertThat(endpoint(local)).isEqualTo(mapOf("path" to "/${row(local)["instanceKey"]}/", "localPort" to 5444, "lanPort" to null))
        assertThat(aliases(lan)).containsExactly("goldcage-${row(lan)["instanceKey"]}-lan")
        assertThat(aliases(local)).isEmpty()

        assertThat(update(local, "lanAccess" to true)).isTrue()
        assertThat(endpoint(local)).containsEntry("lanPort", null)
        operate(local, "restart")
        await(local, "running")
        assertThat(endpoint(local)).containsEntry("lanPort", 5443)
        assertThat(aliases(local)).hasSize(1)

        remove(lan)
        awaitGone(lan)
        assertThat(engine.networks).hasSize(1)
        assertThat(engine.entry!!.networks).containsAll(engine.networks).hasSize(2)
    }

    @Test
    fun entryIsReconnectedAfterItIsRecreated() {
        val id = create("name" to "入口重建", "start" to true)
        await(id, "running")
        assertThat(runtime(id)["warning"]).isNull()

        // 没有入口时桌面照常运行，只是提醒打不开
        engine.entry = null
        awaitUntil { runtime(id)["warning"]?.toString().orEmpty().contains("入口") }
        assertThat(statusOf(id)).isEqualTo("running")

        engine.entry = engine.newEntry()
        awaitUntil { runtime(id)["warning"] == null }
        assertThat(engine.entry!!.networks).containsAll(engine.networks)
    }

    // ── 配置校验 ──

    @Test
    fun conflictingOrInvalidConfigurationIsRejected() {
        val id = create("name" to "甲")

        assertRejected(body("name" to "甲", "remark" to "重名"), "名称已存在")
        assertRejected(body("name" to "乙", "retained" to id), "保留的数据不存在")
        assertRejected(body("name" to "乙", "loginPassword" to "short"), "登录密码")
        assertRejected(body(), "名称不能为空")
        assertThat(count()).isEqualTo(1)

        // 全部桌面共用参数里的镜像，必须是本项目构建的
        jdbcTemplate.update("UPDATE sys_config SET config_value = 'nginx:latest' WHERE config_key = 'desktop.image.default'")
        try {
            assertRejected(body("name" to "丙"), "没有桌面镜像 nginx:latest")
            operate(id, "start")
            awaitUntil { runtime(id)["error"] != null }
            assertThat(runtime(id)["error"] as String).contains("不是本项目构建的桌面镜像")
            assertThat(engine.containers).isEmpty()
        } finally {
            jdbcTemplate.update("UPDATE sys_config SET config_value = 'goldcage-desktop:3' WHERE config_key = 'desktop.image.default'")
        }
    }

    @Test
    fun deletedNamesCanBeUsedAgain() {
        val id = create("name" to "临时")
        remove(id)
        awaitGone(id)

        // 内容完全相同会被防重复提交拦下，所以带上备注
        assertThat(create("name" to "临时", "remark" to "重建")).isNotEqualTo(id)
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

        // 保留的数据可以交给新桌面继续使用，同一份数据只能用一次
        val retained = mapList(options()["retained"]).single()
        assertThat(retained).containsEntry("name", "保留数据")
        jdbcTemplate.update("UPDATE desktop_instance SET keyring_password = 'kept-keyring' WHERE id = ?", kept)
        val reused = create("name" to "接着用", "retained" to kept, "start" to true)
        await(reused, "running")
        assertThat(row(reused)).containsEntry("dataVolume", retained["volume"])
        assertThat(engine.specs[managed().single { it.name.endsWith("desktop") }.id]!!.files.single().content).isEqualTo("kept-keyring")
        assertThat(mapList(options()["retained"])).isEmpty()

        remove(reused, "DATA")
        awaitGone(reused)
        assertThat(engine.removedVolumes).containsExactly(retained["volume"] as String)
        assertThat(mapList(options()["retained"])).isEmpty()
    }

    @Test
    fun volumesSharedWithOtherDesktopsSurviveRemoval() {
        val other = create("name" to "共用者")
        val id = create("name" to "清除")
        jdbcTemplate.update("UPDATE desktop_instance SET import_sources = '/workspace/code=team_code' WHERE id = ?", other)
        jdbcTemplate.update("UPDATE desktop_instance SET import_sources = ? WHERE id = ?", "/workspace/code=team_code\n/skills=own_skills", id)

        remove(id, "DATA")
        awaitGone(id)
        assertThat(engine.removedVolumes).hasSize(2).contains("own_skills").doesNotContain("team_code")
    }

    @Test
    fun oldDirectoriesAreMergedWhenTheContainersAreRebuilt() {
        val id = create("name" to "旧目录")
        val volume = row(id)["dataVolume"] as String
        jdbcTemplate.update("UPDATE desktop_instance SET import_sources = ? WHERE id = ?", "/workspace/code=old_code\n/skills=D:/skills", id)
        engine.volumes += mapOf(volume to "主目录", "old_code" to "代码", "D:/skills" to "技能")

        operate(id, "start")
        await(id, "running")
        assertThat(engine.volumes[volume]).isEqualTo("主目录+代码+技能")
        assertThat(row(id)["importSources"]).isNull()
        assertThat(managed().single { it.name.endsWith("desktop") }.mounts).isEqualTo(mapOf("/config" to volume))
        // 原来的数据卷不动
        assertThat(engine.volumes["old_code"]).isEqualTo("代码")
        assertThat(engine.removedVolumes).isEmpty()

        // 再次重建不会重复合并
        update(id, "memoryMb" to 8192)
        operate(id, "restart")
        await(id, "running")
        assertThat(engine.volumes[volume]).isEqualTo("主目录+代码+技能")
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
        val id = create("name" to "备份", "start" to true)
        await(id, "running")
        val home = row(id)["dataVolume"] as String
        jdbcTemplate.update("UPDATE desktop_instance SET keyring_password = 'first-keyring' WHERE id = ?", id)
        engine.volumes[home] = "登录状态 v1"

        post("/api/desktop/instances/$id/backup", mapOf("remark" to "升级前"))
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        val backup = backups().single()
        assertThat(backup).containsEntry("desktopName", "备份").containsEntry("remark", "升级前").containsEntry("operator", "admin")
        assertThat(backup["targets"] as List<*>).containsExactly("用户数据")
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
        val target = row(fresh)["dataVolume"] as String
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
        val home = row(id)["dataVolume"] as String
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

    /** 旧版备份按目录分成几份，恢复后都在同一个数据卷里；尚未合并的旧目录属于被覆盖的数据。 */
    @Test
    fun backupsWithSeparateDirectoriesCanStillBeRestored() {
        val id = create("name" to "旧备份", "start" to true)
        await(id, "running")
        val volume = row(id)["dataVolume"] as String
        jdbcTemplate.update("UPDATE desktop_instance SET import_sources = '/workspace/code=old_code' WHERE id = ?", id)
        engine.volumes += mapOf(volume to "主目录", "old_code" to "代码")
        post("/api/desktop/instances/$id/backup")
        awaitUntil { backups().size == 1 && statusOf(id) == "running" }
        assertThat(backups().single()["targets"] as List<*>).containsExactly("用户数据", "代码目录")

        engine.volumes[volume] = "后来的内容"
        jdbcTemplate.update("UPDATE desktop_instance SET import_sources = '/skills=old_code' WHERE id = ?", id)
        assertThat(restore(id, backups().single()).statusCode).isEqualTo(HttpStatus.OK)
        awaitUntil { engine.volumes[volume] == "主目录+代码" && statusOf(id) == "running" }
        assertThat(row(id)["importSources"]).isNull()
    }

    @Test
    fun invalidBackupRequestsAreRefused() {
        val id = create("name" to "没启动过")
        assertThat(restore(id, mapOf("key" to "../../etc")).body!!["message"]).isEqualTo("备份不存在或已删除")
        assertThat(post("/api/desktop/instances/$id/backup").body!!["message"] as String).contains("没有启动过")
        jdbcTemplate.update("UPDATE desktop_instance SET applied_hash = 'x', import_sources = '/workspace/code=D:/code' WHERE id = ?", id)
        assertThat(post("/api/desktop/instances/$id/backup", mapOf("remark" to "再试")).body!!["message"] as String).contains("宿主机目录没有合并")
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
        assertThat(row(id)).containsEntry("hostname", "nina-desktop").containsEntry("lanAccess", true).containsEntry("proxyPort", 17890)
            .containsEntry("dataVolume", "desktop_config").containsEntry("memoryMb", 16384).containsEntry("microphone", true).containsEntry("hostAccess", true)
        assertThat(dataOf(post("/api/desktop/instances/$id/connection").body)).containsEntry("loginPassword", "legacy-password-0001")
        assertThat(runtime(id)).containsEntry("status", "running").containsEntry("pendingRestart", false).containsEntry("warning", null)
        // 重建前仍用原来的端口，入口不去碰它的网络
        assertThat(endpoint(id)).isEqualTo(mapOf("path" to "/", "localPort" to 3000, "lanPort" to 3001))
        assertThat(engine.entry!!.networks).hasSize(1)
        assertThat(listDataOf(restTemplate.getJson("/api/desktop/adoption", admin).body)).isEmpty()

        // 改配置并重启后按数据库重建，改用统一入口；数据卷和钥匙环口令都沿用，其余目录合并进来
        engine.volumes += mapOf("desktop_config" to "登录状态", "legacy_scratch-code" to "代码")
        update(id, "memoryMb" to 8192)
        operate(id, "restart")
        await(id, "running")
        assertThat(engine.containers.keys).doesNotContainAnyElementsOf(before.keys)
        val desktop = managed().single { it.name.endsWith("desktop") }
        assertThat(desktop.mounts).isEqualTo(mapOf("/config" to "desktop_config"))
        assertThat(engine.volumes["desktop_config"]).isEqualTo("登录状态+代码")
        assertThat(engine.specs[desktop.id]!!.files.single().content).isEqualTo("legacy-keyring")
        assertThat(managed().single { it.name.endsWith("gateway") }.ports).isEmpty()
        assertThat(endpoint(id)).containsEntry("path", "/${row(id)["instanceKey"]}/").containsEntry("lanPort", 5443)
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
        assertThat(row(id)).containsEntry("memoryMb", 16384).containsEntry("dataVolume", "desktop_config")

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
        // 容器还在使用原来的数据，不能交给别的桌面
        engine.volumes["desktop_config"] = "登录状态"
        assertThat(mapList(options()["retained"])).isEmpty()

        val own = create("name" to "自建")
        val refused = restTemplate.exchangeJson("/api/desktop/instances/$own?scope=RECORD", HttpMethod.DELETE, null, admin)
        assertThat(refused.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
    }

    /** 别的请求正在刷新时，后来的请求要等它完成，不能拿到变化之前的状态。 */
    @Test
    fun readersWaitForARefreshAlreadyInProgress() {
        restTemplate.getJson("/api/desktop/runtime", admin)
        val id = create("name" to "刚新建")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        engine.beforeInfo = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
        }

        val first = CompletableFuture.supplyAsync { runtime(id) }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
        val second = CompletableFuture.supplyAsync { runtime(id) }
        Thread.sleep(200)
        release.countDown()

        assertThat(listOf(first, second).map { it.get(5, TimeUnit.SECONDS)["status"] }).containsOnly("not_created")
    }

    /** 状态每两秒刷新一次，桌面多时逐台查询会一直占用 Docker。 */
    @Test
    fun refreshingDoesNotQueryEveryDesktopSeparately() {
        val ids = List(3) { create("name" to "第 $it 台") }
        val keys = ids.map { row(it)["instanceKey"] as String }
        engine.queries.clear()

        // 新增后的第一次读取一定会刷新
        create("name" to "再加一台")
        ids.forEach { assertThat(runtime(it)["status"]).isEqualTo("not_created") }

        assertThat(engine.queries).contains(mapOf("goldcage.desktop.key" to null))
        assertThat(engine.queries.map { it["goldcage.desktop.key"] }).doesNotContainAnyElementsOf(keys)
    }

    // ── 订阅 ──

    @Test
    fun subscribedDesktopRunsItsOwnProxyAndNeverShowsTheLink() {
        val id = create("name" to "订阅", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        await(id, "running")
        val other = create("name" to "另一台", "proxyType" to "subscription", "subscriptionUrl" to "https://other.example.com/x", "start" to true)
        await(other, "running")

        assertThat(roles(id)).containsExactlyInAnyOrder("gateway", "desktop", "proxy")
        val key = row(id)["instanceKey"]
        assertThat(engine.specs.getValue(proxyOf(id).id).networkMode).isEqualTo("goldcage-$key")
        assertThat(row(id)).containsEntry("subscriptionHost", "sub.example.com").containsEntry("proxyNode", "日本 02")
        assertThat(runtime(id)["proxy"]).isNotNull()

        // 每台桌面的订阅和节点互不影响
        assertThat(subscription(id)).containsEntry("current", "日本 02").containsEntry("problem", null).containsEntry("totalBytes", 100)
        assertThat(subscription(other)).containsEntry("current", "🇭🇰 香港 01")
        assertThat(nodes(subscription(id))).isEqualTo(mapOf("🇭🇰 香港 01" to 80, "日本 02" to 120, "断开" to null))

        // 链接相当于订阅的密码：接口、导出和操作日志都不能出现
        update(id, "subscriptionUrl" to LINK, "remark" to "没有换订阅")
        assertThat(row(id)).containsEntry("proxyNode", "日本 02")
        val logged = jdbcTemplate.queryForList("SELECT request_params FROM sys_oper_log WHERE module = '远程桌面管理' ORDER BY id DESC LIMIT 5", String::class.java)
        val exported = restTemplate.getSheet("/api/desktop/instances/export", admin)
        assertThat("${row(id)} ${runtime(id)} ${subscription(id)} ${options()} $logged $exported").contains("没有换订阅", "订阅 sub.example.com · 日本 02").doesNotContain("secret")
    }

    /** 用户选定节点往往是为了固定的出口 IP：节点用不了时宁可断网，也不能悄悄换成别的。 */
    @Test
    fun chosenNodeIsNeverReplacedByAnother() {
        val id = create("name" to "固定节点", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        await(id, "running")
        assertThat(subscription(id)).containsEntry("current", "日本 02")

        // mihomo 自动更新订阅后节点消失：断网并在卡片上提醒
        engine.networkStatus = "000 0.000"
        engine.mihomo.nodes = mapOf("🇭🇰 香港 01" to 80)
        engine.mihomo.downloadAgain()
        assertThat(subscription(id)).containsEntry("current", null)
        assertThat(subscription(id)["problem"] as String).contains("「日本 02」不在正在使用的订阅里", "桌面已断网")
        awaitUntil { runtime(id)["warning"]?.toString().orEmpty().contains("桌面已断网") }

        // 手动更新订阅也一样；节点回来后自动恢复，提醒消失
        assertThat(dataOf(post("/api/desktop/instances/$id/subscription/refresh").body)).containsEntry("current", null)
        engine.networkStatus = "204 0.120"
        engine.mihomo.nodes = mapOf("🇭🇰 香港 01" to 80, "日本 02" to 120)
        engine.mihomo.downloadAgain()
        awaitUntil { subscription(id)["current"] == "日本 02" && runtime(id)["warning"] == null }
    }

    /** 启动时订阅服务器正好坏了：桌面照常打开但不能上网，订阅恢复后用的仍是选定的节点。 */
    @Test
    fun chosenNodeTakesEffectOnceTheSubscriptionIsBack() {
        engine.mihomo.downloadFailure = "503 Service Unavailable"
        engine.networkStatus = "000 0.000"
        val chosen = create("name" to "先断网后恢复", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        val auto = create("name" to "先断网后自动", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        await(chosen, "running")
        await(auto, "running")
        assertThat(subscription(chosen)).containsEntry("current", null)
        assertThat(runtime(chosen)["warning"] as String).contains("还没有读到节点")

        engine.networkStatus = "204 0.120"
        engine.mihomo.downloadFailure = null
        engine.mihomo.downloadAgain()
        awaitUntil { subscription(chosen)["current"] == "日本 02" && runtime(chosen)["warning"] == null }
        assertThat(subscription(auto)).containsEntry("current", "🇭🇰 香港 01")
    }

    /** 首次启动要联网安装程序：订阅下载得晚时，一有节点就选上，不等启动完。 */
    @Test
    fun nodeIsChosenWhileTheDesktopIsStillStarting() {
        engine.mihomo.downloadFailure = "503 Service Unavailable"
        engine.startingRoles = setOf("desktop")
        val id = create("name" to "还在启动", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        awaitUntil { runtime(id)["step"]?.toString().orEmpty().startsWith("正在等待桌面就绪") }
        assertThat(subscription(id)).containsEntry("current", null)

        engine.mihomo.hosts = mapOf("node.airport.test" to "real.airport.test")
        engine.mihomo.downloadFailure = null
        engine.mihomo.downloadAgain()
        awaitUntil { subscription(id)["current"] == "日本 02" && nodes(subscription(id))["日本 02"] == 120 }
        assertThat(statusOf(id)).isEqualTo("starting")
        engine.finishStarting()
        await(id, "running")
    }

    /** 有些机场的节点地址只是代号，要按订阅自带的对照表换算。 */
    @Test
    fun nodesBehindAnAddressMappingAreReachable() {
        engine.mihomo.hosts = mapOf("+.airport.test" to "real.provider.test")
        val reachable = mapOf("🇭🇰 香港 01" to 80, "日本 02" to 120, "断开" to null)
        assertThat(nodes(dataOf(post("/api/desktop/subscription/preview", mapOf("url" to LINK)).body))).isEqualTo(reachable)

        val id = create("name" to "对照表", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        await(id, "running")
        assertThat(nodes(subscription(id))).isEqualTo(reachable)
        fun config() = engine.files.getValue("${proxyOf(id).id}:/root/.config/mihomo/config.yaml")
        // 只写入节点用得到的，机场不能借此改写其他域名；重启和升级都不受影响
        assertThat(objectMapper.readTree(config())["hosts"].properties().map { it.key }).containsExactly("+.airport.test")
        assertThat(engine.files.keys).noneMatch { it.endsWith(".next") }
        assertThat(runtime(id)).containsEntry("pendingRestart", false)

        // mihomo 自动更新订阅后对照表变了，后端跟着更新，选定的节点不变
        engine.mihomo.hosts = mapOf("node.airport.test" to "moved.provider.test")
        engine.mihomo.downloadAgain()
        awaitUntil { nodes(subscription(id)) == reachable }
        assertThat(subscription(id)).containsEntry("current", "日本 02")

        // 有等待重启的修改时也要跟着更新，否则重启之前一直上不了网
        assertThat(update(id, "memoryMb" to 4096)).isTrue()
        engine.mihomo.hosts = mapOf("node.airport.test" to "third.provider.test")
        engine.mihomo.downloadAgain()
        awaitUntil { nodes(subscription(id)) == reachable }
        assertThat(subscription(id)).containsEntry("current", "日本 02")

        // 对照表写错时不采用，代理继续使用原来的配置
        val before = config()
        engine.mihomo.refusesConfig = true
        engine.mihomo.hosts = mapOf("node.airport.test" to "broken.provider.test")
        assertThat(post("/api/desktop/instances/$id/subscription/refresh").statusCode).isEqualTo(HttpStatus.OK)
        assertThat(config()).isEqualTo(before)
        assertThat(engine.files.keys).noneMatch { it.endsWith(".next") }
    }

    /** 一台桌面的硬件配置损坏时，其他桌面的节点照样自动恢复。 */
    @Test
    fun brokenHardwareDoesNotKeepOthersFromTheirNode() {
        engine.mihomo.downloadFailure = "503 Service Unavailable"
        val broken = create("name" to "硬件损坏", "hardwareKey" to "office", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        val healthy = create("name" to "硬件正常", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        await(broken, "running")
        await(healthy, "running")
        jdbcTemplate.update("UPDATE desktop_instance SET hardware_key = 'gone' WHERE id = ?", broken)
        awaitUntil { runtime(broken)["error"]?.toString().orEmpty().contains("desktop.hardware.gone") }
        assertThat(subscription(healthy)).containsEntry("current", null)

        engine.mihomo.downloadFailure = null
        engine.mihomo.downloadAgain()
        awaitUntil { subscription(healthy)["current"] == "日本 02" }
    }

    @Test
    fun missingOrBrokenProxyIsReportedAndCleanedUp() {
        val id = create("name" to "代理故障", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        await(id, "running")

        engine.remove(proxyOf(id).id)
        awaitUntil { statusOf(id) == "error" }
        assertThat(runtime(id)["step"] as String).contains("订阅代理容器不存在")
        operate(id, "restart")
        awaitUntil { statusOf(id) == "running" && roles(id) == setOf("gateway", "desktop", "proxy") }

        // 代理一直没有就绪：启动失败，不留下还在运行的容器
        operate(id, "stop")
        await(id, "stopped")
        engine.healthAfterStart = "starting"
        operate(id, "start")
        awaitUntil { runtime(id)["error"]?.toString().orEmpty().contains("订阅代理超过") }
        assertThat(statusOf(id)).isEqualTo("stopped")
        assertThat(containersOf(id)).hasSize(3).noneMatch { it.running }
    }

    @Test
    fun unfinishedSpeedTestsAreNotPassedOffAsNew() {
        val id = create("name" to "测速", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        await(id, "running")
        assertThat(dataOf(post("/api/desktop/instances/$id/subscription/test").body)).containsEntry("untested", 0)

        engine.mihomo.stuck = setOf("断开")
        assertThat(dataOf(post("/api/desktop/instances/$id/subscription/test").body)).containsEntry("untested", 1)

        engine.mihomo.stuck = setOf("🇭🇰 香港 01", "日本 02", "断开")
        val failed = post("/api/desktop/instances/$id/subscription/test")
        assertThat(failed.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(failed.body!!["message"] as String).contains("测速没有完成")
    }

    @Test
    fun nodesAreSwitchedWithoutRestarting() {
        val id = create("name" to "换节点", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        await(id, "running")
        val containers = managed().map { it.id }
        assertThat(subscription(id)).containsEntry("current", "🇭🇰 香港 01")

        assertThat(update(id, "proxyNode" to "日本 02")).isFalse()
        assertThat(subscription(id)).containsEntry("current", "日本 02")
        assertThat(runtime(id)).containsEntry("pendingRestart", false)
        assertThat(managed().map { it.id }).containsExactlyInAnyOrderElementsOf(containers)

        // 选了连不上的节点时照样切换，但说明问题；改回自动选择也立即生效
        update(id, "proxyNode" to "断开")
        assertThat(subscription(id)["problem"] as String).contains("「断开」连不上")
        update(id, "proxyNode" to "")
        assertThat(subscription(id)).containsEntry("current", "🇭🇰 香港 01").containsEntry("problem", null)

        val refused = restTemplate.exchangeJson("/api/desktop/instances/$id", HttpMethod.PUT, body("proxyNode" to "没有这个"), admin)
        assertThat(refused.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(refused.body!!["message"] as String).contains("配置已保存", "「没有这个」不在订阅里")

        // 重新启动后仍是选定的节点
        update(id, "proxyNode" to "日本 02")
        operate(id, "restart")
        awaitUntil { statusOf(id) == "running" && subscription(id)["current"] == "日本 02" }
    }

    @Test
    fun changingTheLinkOrTheModeTakesARestart() {
        val id = create("name" to "换订阅", "proxyType" to "subscription", "subscriptionUrl" to LINK, "proxyNode" to "日本 02", "start" to true)
        await(id, "running")
        val first = proxyOf(id).id

        assertThat(update(id, "subscriptionUrl" to "https://new.example.com/x")).isTrue()
        assertThat(row(id)).containsEntry("subscriptionHost", "new.example.com").containsEntry("proxyNode", null)
        assertThat(subscription(id)).describedAs("重启前不动正在使用的节点").containsEntry("current", "日本 02")
        // 新订阅的节点不在正在使用的旧订阅里，重启前保存不应报错
        engine.mihomo.nodes = mapOf("新节点" to 30)
        assertThat(update(id, "proxyNode" to "新节点")).isTrue()
        operate(id, "restart")
        awaitUntil { statusOf(id) == "running" && proxyOf(id).id != first }
        assertThat(subscription(id)).containsEntry("current", "新节点")

        // 改成直连后不再需要代理容器；改回订阅时仍记得链接
        assertThat(update(id, "proxyType" to "direct")).isTrue()
        operate(id, "restart")
        awaitUntil { statusOf(id) == "running" && roles(id) == setOf("gateway", "desktop") }
        assertThat(restTemplate.getJson("/api/desktop/instances/$id/subscription", admin).body!!["data"]).isNull()
        assertThat(update(id, "proxyType" to "subscription")).isTrue()

        remove(id)
        awaitGone(id)
        assertThat(engine.containers).isEmpty()
        assertThat(engine.networks).isEmpty()
    }

    @Test
    fun runningSubscriptionCanBeTestedAndRefreshed() {
        val id = create("name" to "刷新", "proxyType" to "subscription", "subscriptionUrl" to LINK, "start" to true)
        await(id, "running")

        engine.mihomo.nodes = mapOf("🇭🇰 香港 01" to null, "日本 02" to 40, "新加坡 03" to 60)
        assertThat(nodes(dataOf(post("/api/desktop/instances/$id/subscription/test").body))).isEqualTo(mapOf("🇭🇰 香港 01" to null, "日本 02" to 40, "断开" to null))
        val refreshed = dataOf(post("/api/desktop/instances/$id/subscription/refresh").body)
        assertThat(nodes(refreshed)).containsEntry("新加坡 03", 60)
        assertThat(refreshed).containsEntry("current", "日本 02")

        // 更新后顺便重新检测网络；不能上网时直接说明是订阅的哪里有问题，恢复后提醒消失
        engine.mihomo.nodes = mapOf("🇭🇰 香港 01" to null, "日本 02" to null)
        engine.networkStatus = "000 0.000"
        post("/api/desktop/instances/$id/subscription/refresh")
        awaitUntil { runtime(id)["warning"]?.toString().orEmpty().contains("全部节点都连不上") }
        engine.mihomo.nodes = mapOf("🇭🇰 香港 01" to 50, "日本 02" to 40)
        engine.networkStatus = "204 0.120"
        update(id, "proxyNode" to "日本 02")
        awaitUntil { runtime(id)["warning"] == null }

        // 下载失败时继续使用原来的节点，原因里不带链接
        engine.mihomo.downloadFailure = "Get \"$LINK\": context deadline exceeded"
        val failed = post("/api/desktop/instances/$id/subscription/refresh")
        assertThat(failed.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(failed.body!!["message"] as String).contains("连不上订阅服务器").doesNotContain("secret")
        assertThat(nodes(subscription(id))).hasSize(2)

        operate(id, "stop")
        await(id, "stopped")
        assertThat(post("/api/desktop/instances/$id/subscription/test").body!!["message"] as String).contains("没有在运行")
    }

    @Test
    fun nodesCanBeReadBeforeSaving() {
        val preview = dataOf(post("/api/desktop/subscription/preview", mapOf("url" to LINK)).body)
        assertThat(nodes(preview)).isEqualTo(mapOf("🇭🇰 香港 01" to 80, "日本 02" to 120, "断开" to null))
        assertThat(engine.containers).isEmpty()

        // 编辑时没有填写新链接，用已保存的
        val id = create("name" to "已保存", "proxyType" to "subscription", "subscriptionUrl" to LINK)
        assertThat(nodes(dataOf(post("/api/desktop/subscription/preview", mapOf("id" to id)).body))).hasSize(3)

        engine.mihomo.downloadFailure = "403 Forbidden"
        val failed = post("/api/desktop/subscription/preview", mapOf("url" to LINK, "id" to id))
        assertThat(failed.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(failed.body!!["message"] as String).contains("返回 403").doesNotContain("secret")
        assertThat(engine.containers).isEmpty()

        for (url in listOf("", "http://sub.example.com/x", "file:///etc/passwd")) {
            assertThat(post("/api/desktop/subscription/preview", mapOf("url" to url)).statusCode).describedAs(url).isEqualTo(HttpStatus.BAD_REQUEST)
        }
        assertRejected(body("name" to "没有链接", "proxyType" to "subscription"), "请填写订阅链接")
    }

    /** 读取订阅会启动容器，也能试出已保存的链接有哪些节点，只给能新增或修改桌面的人。 */
    @Test
    fun previewFollowsTheAddAndEditPermissions() {
        val foreign = create("name" to "管理员的", "proxyType" to "subscription", "subscriptionUrl" to LINK)
        fun preview(headers: HttpHeaders, body: Map<String, Any?>) = restTemplate.exchangeJson("/api/desktop/subscription/preview", HttpMethod.POST, body, headers)
        val viewer = userWith("desk_view", "ALL", "desktop:instance:list")
        val creator = userWith("desk_add", "ALL", "desktop:instance:list", "desktop:instance:add")
        val editor = userWith("desk_edit", "SELF", "desktop:instance:list", "desktop:instance:edit")

        assertThat(preview(viewer, mapOf("url" to LINK)).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(preview(creator, mapOf("url" to LINK)).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(preview(creator, mapOf("id" to foreign)).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(preview(editor, mapOf("url" to LINK)).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(preview(editor, mapOf("id" to foreign)).body!!["message"]).isEqualTo("桌面不存在或已删除")
        assertThat(restTemplate.exchangeJson("/api/desktop/instances/$foreign/subscription/test", HttpMethod.POST, emptyMap<String, Any>(), viewer).statusCode)
            .isEqualTo(HttpStatus.FORBIDDEN)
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
            HttpMethod.POST to "/subscription/preview", HttpMethod.GET to "/instances/$id/subscription", HttpMethod.POST to "/instances/$id/subscription/test",
            HttpMethod.POST to "/instances/$id/subscription/refresh",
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

    private fun options(): JsonMap = dataOf(restTemplate.getJson("/api/desktop/instances/options", admin).body)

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

    @Suppress("UNCHECKED_CAST")
    private fun endpoint(id: Long): JsonMap = runtime(id)["endpoint"] as JsonMap

    /** 局域网入口按别名查找桌面。 */
    private fun aliases(id: Long): List<String> =
        engine.specs.getValue(managed().single { it.name == "goldcage-${row(id)["instanceKey"]}-gateway" }.id).aliases

    private fun containersOf(id: Long): List<ContainerSnapshot> = engine.list(mapOf("goldcage.desktop.key" to row(id)["instanceKey"] as String))

    private fun roles(id: Long): Set<String> = containersOf(id).map { it.labels.getValue("goldcage.desktop.role") }.toSet()

    private fun proxyOf(id: Long): ContainerSnapshot = containersOf(id).single { it.labels["goldcage.desktop.role"] == "proxy" }

    private fun subscription(id: Long): JsonMap = dataOf(restTemplate.getJson("/api/desktop/instances/$id/subscription", admin).body)

    /** 节点名 → 延迟。 */
    private fun nodes(subscription: JsonMap): Map<String, Any?> = mapList(subscription["nodes"]).associate { it["name"] as String to it["delayMs"] }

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

    private companion object {
        const val LINK = "https://sub.example.com/link?key=secret-link"
    }
}
