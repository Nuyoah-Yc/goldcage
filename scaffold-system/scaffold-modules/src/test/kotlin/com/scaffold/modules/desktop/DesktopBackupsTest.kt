package com.scaffold.modules.desktop

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.engine.DockerContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.MountSpec
import com.scaffold.modules.desktop.service.DesktopBackups
import com.scaffold.modules.desktop.service.DesktopRules
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** 用真实的 Docker 验证数据卷的备份与恢复；只使用随机命名的临时数据卷，结束后删除。需要本机 Docker 在运行。 */
class DesktopBackupsTest {

    @TempDir
    private lateinit var directory: Path

    private val engine = DockerContainerEngine("")
    private val key = DesktopRules.randomKey()
    private val instance = DesktopInstance().apply {
        instanceKey = key
        instanceName = "备份测试"
        image = IMAGE
        createBy = "Tester"
        keyringPassword = "keyring"
        homeSource = "gctest_home_$key"
        skillsSource = "gctest_skills_$key"
        desktopSource = "gctest_desktop_$key"
        downloadsSource = "gctest_downloads_$key"
        codeSource = "/tmp/host-directory"
    }

    private val backups by lazy { DesktopBackups(engine, jacksonObjectMapper(), directory.resolve("backups").toString()) }

    @BeforeEach
    fun pullImage() {
        if (engine.imageId(IMAGE) == null) engine.pull(IMAGE) {}
    }

    @AfterEach
    fun cleanup() {
        DesktopBackups.volumesOf(instance).values.forEach(engine::removeVolume)
        engine.destroy()
    }

    @Test
    fun contentOwnershipAndLinksSurviveARoundTrip() {
        inVolumes(
            """
            umask 077; mkdir -p '/config/资料 夹/a' /workspace/Desktop
            echo secret > '/config/资料 夹/a/登录'; ln '/config/资料 夹/a/登录' /config/hard; ln -s hard /config/soft
            chown -R 1000:1000 /config; chmod 640 /config/hard; echo shared > /workspace/Desktop/note
            """
        )
        val before = inVolumes(LISTING)
        val steps = mutableListOf<String>()
        val saved = backups.save(instance, "说明", "tester") { steps += it }

        assertThat(steps).anyMatch { it.startsWith("正在备份用户数据") }
        assertThat(saved.files.map { it.target }).containsExactly("/config", "/skills", "/workspace/Desktop", "/workspace/Downloads")
        assertThat(backups.list()).containsExactly(saved)
        assertThat(saved.keyringPassword).isEqualTo("keyring")

        inVolumes("rm -rf '/config/资料 夹'; echo changed > /config/hard; echo extra > /config/.hidden; echo x > /workspace/Desktop/new")
        assertThat(inVolumes(LISTING)).isNotEqualTo(before)
        backups.verify(saved) {}
        backups.load(instance, saved) {}
        assertThat(inVolumes(LISTING)).isEqualTo(before)

        assertThat(backups.delete(saved)).isTrue()
        assertThat(backups.list()).isEmpty()
    }

    @Test
    fun abortedBackupLeavesNothingBehind() {
        inVolumes("dd if=/dev/urandom of=/config/big bs=1M count=64 2>/dev/null")
        assertThatThrownBy { backups.save(instance, null, "tester") { error("停止") } }.hasMessage("停止")

        assertThat(Files.list(directory.resolve("backups")).use { it.count() }).isZero()
        assertThat(engine.list(mapOf("goldcage.desktop.helper" to key))).isEmpty()
        assertThatThrownBy { engine.openArchive(helperFor("true"), "/missing") }.isInstanceOf(EngineException::class.java)
        engine.list(mapOf("goldcage.desktop.helper" to key)).forEach { engine.remove(it.id) }
    }

    private fun helperFor(script: String): String = engine.createHelper(
        IMAGE, listOf("sh", "-c", script), DesktopBackups.volumesOf(instance).map { (target, source) -> MountSpec(source, target) },
        mapOf("goldcage.desktop.helper" to key),
    )

    /** 在挂着同一组数据卷的临时容器里执行脚本，返回输出。 */
    private fun inVolumes(script: String): String {
        val id = helperFor("set -e; ${script.trimIndent()}")
        try {
            assertThat(engine.runHelper(id, Duration.ofSeconds(30))).describedAs(engine.logs(id, 20)).isZero()
            return engine.logs(id, 200).lines().joinToString("\n") { it.substringAfter(' ', "") }
        } finally {
            engine.remove(id)
        }
    }

    private companion object {
        const val IMAGE = "redis:7-alpine"
        const val LISTING = "find /config /skills /workspace/Desktop /workspace/Downloads -exec stat -c '%n %A %u:%g %h %s %N' {} + | sort; cat /config/hard /workspace/Desktop/note"
    }
}
