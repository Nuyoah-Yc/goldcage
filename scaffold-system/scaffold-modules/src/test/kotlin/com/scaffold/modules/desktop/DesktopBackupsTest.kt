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
        createBy = "Tester"
        keyringPassword = "keyring"
        dataVolume = "gctest_data_$key"
        importSources = "/skills=gctest_skills_$key\n/workspace/Desktop=gctest_desktop_$key\n/workspace/code=gctest_code_$key"
    }
    private val used = instance.volumes().values.toList()

    private val backups by lazy { DesktopBackups(engine, jacksonObjectMapper(), directory.resolve("backups").toString()) }

    @BeforeEach
    fun pullImage() {
        if (engine.imageId(IMAGE) == null) engine.pull(IMAGE) {}
    }

    @AfterEach
    fun cleanup() {
        used.forEach(engine::removeVolume)
        engine.destroy()
    }

    @Test
    fun contentOwnershipAndLinksSurviveARoundTrip() {
        inVolumes(
            """
            umask 077; mkdir -p '/config/资料 夹/a'
            echo secret > '/config/资料 夹/a/登录'; ln '/config/资料 夹/a/登录' /config/hard; ln -s hard /config/soft
            chown -R 1000:1000 /config; chmod 640 /config/hard
            """
        )
        instance.importSources = null
        val before = inVolumes(LISTING)
        val steps = mutableListOf<String>()
        val saved = backups.save(instance, IMAGE, "说明", "tester") { steps += it }

        assertThat(steps).anyMatch { it.startsWith("正在备份用户数据") }
        assertThat(saved.files.map { it.target }).containsExactly("/config")
        assertThat(backups.list()).containsExactly(saved)
        assertThat(saved.keyringPassword).isEqualTo("keyring")

        inVolumes("rm -rf '/config/资料 夹'; echo changed > /config/hard; echo extra > /config/.hidden")
        assertThat(inVolumes(LISTING)).isNotEqualTo(before)
        backups.verify(saved) {}
        backups.load(instance, IMAGE, saved) {}
        assertThat(inVolumes(LISTING)).isEqualTo(before)

        assertThat(backups.delete(saved)).isTrue()
        assertThat(backups.list()).isEmpty()
    }

    /** 旧版桌面的几个目录分开存放：合并、以及用旧版备份恢复，都要落到数据卷里的同一位置。 */
    @Test
    fun separateDirectoriesEndUpInTheSingleVolume() {
        inVolumes(
            """
            echo home > /config/f; mkdir -p /workspace/code/项目; echo code > '/workspace/code/项目/main.kt'; ln -s main.kt '/workspace/code/项目/link'
            echo skill > /skills/s; chown -R 1000:1000 /workspace/code /skills; chmod 600 /skills/s
            """
        )
        val old = backups.save(instance, IMAGE, null, "tester") {}
        assertThat(old.files.map { it.target }).containsExactly("/config", "/skills", "/workspace/Desktop", "/workspace/code")

        // 重复执行结果相同，中途失败后可以重来
        backups.merge(instance, IMAGE)
        backups.merge(instance, IMAGE)
        instance.importSources = null
        val merged = inVolumes(LAYOUT)
        assertThat(merged).contains("/config/f 0:0", "/config/skills/s 1000:1000 600", "/config/workspace 1000:1000", "/config/workspace/code/项目/main.kt 1000:1000", "/config/workspace/Desktop 1000:1000", "main.kt=code")

        inVolumes("find /config -mindepth 1 -delete; echo later > /config/later")
        backups.verify(old) {}
        backups.load(instance, IMAGE, old) {}
        // 空目录的属主取自各数据卷自身，其余完全一致
        assertThat(inVolumes(LAYOUT).lines().filterNot { "/Desktop " in it }).isEqualTo(merged.lines().filterNot { "/Desktop " in it })
    }

    @Test
    fun abortedBackupLeavesNothingBehind() {
        inVolumes("dd if=/dev/urandom of=/config/big bs=1M count=64 2>/dev/null")
        assertThatThrownBy { backups.save(instance, IMAGE, null, "tester") { error("停止") } }.hasMessage("停止")

        assertThat(Files.list(directory.resolve("backups")).use { it.count() }).isZero()
        assertThat(engine.list(mapOf("goldcage.desktop.helper" to key))).isEmpty()
        assertThatThrownBy { engine.openArchive(helperFor("true"), "/missing") }.isInstanceOf(EngineException::class.java)
        engine.list(mapOf("goldcage.desktop.helper" to key)).forEach { engine.remove(it.id) }
    }

    private fun helperFor(script: String): String = engine.createHelper(
        IMAGE, listOf("sh", "-c", script), instance.volumes().map { (target, source) -> MountSpec(source, target) },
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
        const val LISTING = "find /config -exec stat -c '%n %A %u:%g %h %N' {} + | sort; cat /config/hard"
        const val LAYOUT = "find /config -mindepth 1 -exec stat -c '%n %u:%g %a' {} + | sort; echo main.kt=\$(cat /config/workspace/code/项目/link)"
    }
}
