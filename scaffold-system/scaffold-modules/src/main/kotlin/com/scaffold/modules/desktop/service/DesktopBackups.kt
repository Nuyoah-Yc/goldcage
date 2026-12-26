package com.scaffold.modules.desktop.service

import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.modules.desktop.domain.BackupFile
import com.scaffold.modules.desktop.domain.BackupManifest
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.MountTarget
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.MountSpec
import com.scaffold.modules.desktop.engine.isVolumeName
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** 临时容器的标签，值为桌面标识；中途断电留下的容器据此清理。 */
const val LABEL_HELPER = "goldcage.desktop.helper"

/**
 * 桌面数据的备份与恢复。每份备份是一个独立目录，每个数据卷对应其中一个 `.tar.gz`，说明写在 [MANIFEST] 里。
 * 备份的清单以这些目录为准，不存数据库：数据库或 Docker 重装后，把目录放回来就能继续使用。
 *
 * 旧版的备份按目录分成几份，恢复时一并放进同一个数据卷。
 */
@Component
class DesktopBackups(
    private val engine: ContainerEngine,
    private val json: ObjectMapper,
    @Value("\${scaffold.desktop.backup-dir:./backups}") directory: String,
) {

    private val root: Path = Path.of(directory.trim()).toAbsolutePath().normalize()
    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // ── 清单 ──

    /** 全部备份，新的在前；读不出说明的目录跳过。 */
    fun list(): List<BackupManifest> {
        if (!Files.isDirectory(root)) return emptyList()
        val directories = Files.list(root).use { stream -> stream.filter { KEY.matches(it.fileName.toString()) }.toList() }
        return directories.mapNotNull(::read).sortedByDescending { it.key }
    }

    fun find(key: String): BackupManifest? = if (KEY.matches(key)) read(root.resolve(key)) else null

    private fun read(directory: Path): BackupManifest? = try {
        json.readValue(directory.resolve(MANIFEST).toFile(), BackupManifest::class.java).takeIf { it.key == directory.fileName.toString() }
    } catch (ex: IOException) {
        log.debug("跳过无法识别的备份 {}：{}", directory, ex.message)
        null
    }

    /** 删除一份备份；正在用它恢复时返回 false。 */
    fun delete(backup: BackupManifest): Boolean {
        if (!busy.add(backup.key)) return false
        try {
            erase(root.resolve(backup.key))
        } catch (ex: IOException) {
            throw EngineException("备份删除失败：${ex.message}", ex)
        } finally {
            busy -= backup.key
        }
        return true
    }

    // ── 备份 ──

    /**
     * 保存 [instance] 的全部数据卷。调用前应先停止桌面。
     * 先写到临时目录，全部完成才改成正式名字，中途失败或断电不会留下看起来可用的半份备份。
     */
    fun save(instance: DesktopInstance, image: String, remark: String?, operatorName: String, progress: (String) -> Unit): BackupManifest {
        val volumes = instance.volumes()
        val now = LocalDateTime.now()
        val key = "${now.format(KEY_TIME)}-${instance.instanceKey}"
        val partial = root.resolve("$PARTIAL${instance.instanceKey}")
        try {
            prepare(partial)
            val mounts = volumes.map { (target, volume) -> MountSpec(volume, target) }
            // 只读取，不会启动这个容器
            val files = withHelper(instance, image, mounts, listOf("true")) { helper ->
                volumes.keys.map { target ->
                    val name = fileName(target)
                    val size = engine.openArchive(helper, target).use { source ->
                        compress(source, partial.resolve(name)) { bytes -> progress("正在备份${label(target)} ${readableSize(bytes)}") }
                    }
                    BackupFile(target, name, size)
                }
            }
            val manifest = BackupManifest(
                key = key, desktopKey = instance.instanceKey, desktopName = instance.instanceName, owner = instance.createBy.orEmpty(),
                operator = operatorName, createdAt = now.format(DISPLAY_TIME), remark = remark, image = image,
                keyringPassword = instance.keyringPassword, files = files,
            )
            write { json.writerWithDefaultPrettyPrinter().writeValue(partial.resolve(MANIFEST).toFile(), manifest) }
            write { Files.move(partial, root.resolve(key)) }
            return manifest
        } finally {
            runCatching { erase(partial) }
        }
    }

    private fun prepare(partial: Path) = write {
        Files.createDirectories(root)
        erase(partial)
        Files.createDirectory(partial)
        if (Files.getFileStore(partial).usableSpace < MIN_FREE_BYTES) throw EngineException("存放备份的磁盘剩余空间不足 1 GB，请先清理")
    }

    private fun compress(source: InputStream, file: Path, onBytes: (Long) -> Unit): Long {
        write { FastGzip(Files.newOutputStream(file)) }.use { output -> copy(source, output, onBytes) }
        return write { Files.size(file) }
    }

    // ── 恢复 ──

    /** 完整读一遍备份，确认没有损坏。清空原有数据之前必须先通过这一步。 */
    fun verify(backup: BackupManifest, progress: (String) -> Unit) {
        for (item in backup.files) {
            val file = root.resolve(backup.key).resolve(fileName(item.target))
            try {
                GZIPInputStream(Files.newInputStream(file), BUFFER).use { input ->
                    copy(input, OutputStream.nullOutputStream()) { bytes -> progress("正在检查备份 ${readableSize(bytes)}") }
                }
            } catch (ex: EngineException) {
                throw EngineException("备份文件缺失或已损坏，没有改动桌面的数据", ex)
            } catch (ex: IOException) {
                throw EngineException("备份文件缺失或已损坏，没有改动桌面的数据", ex)
            }
        }
    }

    /** 用 [backup] 覆盖 [instance] 的数据卷：先清空，再解压。调用前应先停止桌面并 [verify]。 */
    fun load(instance: DesktopInstance, image: String, backup: BackupManifest, progress: (String) -> Unit) {
        val wipe = buildString {
            append("find ${MountTarget.HOME} -mindepth 1 -delete")
            // 解压要求上级目录已经存在，旧版备份中 /workspace 下的几个目录需要它
            if (backup.files.any { it.target.startsWith("/workspace/") }) append(" && install -d -o 1000 -g 1000 ${MountTarget.HOME}/workspace")
        }
        withHelper(instance, image, listOf(MountSpec(instance.dataVolume, MountTarget.HOME)), listOf("sh", "-c", wipe)) { helper ->
            progress("正在清空原有数据")
            if (engine.runHelper(helper, WIPE_TIMEOUT) != 0) throw EngineException("原有数据没有清空，可能有其他容器正在使用数据卷 ${instance.dataVolume}")
            for (target in backup.files.map { it.target }) {
                progress("正在恢复${label(target)}")
                val file = root.resolve(backup.key).resolve(fileName(target))
                // 引擎能直接解压 gzip，原样发送比先解压再传快得多
                ProgressStream(Files.newInputStream(file)) { bytes -> progress("正在恢复${label(target)} ${readableSize(bytes)}") }.use { input ->
                    engine.extractArchive(helper, parentInVolume(target), input)
                }
            }
        }
    }

    // ── 合并旧目录 ──

    /**
     * 把原来分开存放的目录复制进数据卷，之后桌面只挂这一个。原来的数据卷和宿主机目录保持不变。
     * 调用前应先删除桌面的容器；中途失败可以重来，已复制的内容会被重新覆盖。
     */
    fun merge(instance: DesktopInstance, image: String) {
        val imports = instance.imports().entries.toList()
        val mounts = imports.mapIndexed { index, item -> MountSpec(item.value, "/import/$index") } + MountSpec(instance.dataVolume, "/data")
        val script = buildString {
            // 中间的 workspace 目录也要归桌面用户，否则在里面建不了新目录
            append("set -e\ninstall -d -o 1000 -g 1000 /data/workspace\n")
            imports.forEachIndexed { index, item ->
                val directory = "/data" + inVolume(item.key).removePrefix(MountTarget.HOME)
                append("install -d '$directory'\ncp -a /import/$index/. '$directory/'\n")
                // Docker Desktop 上宿主机目录里的文件都显示为 root 所有，桌面用户要能改写；数据卷里的文件保持原样
                append(if (isVolumeName(item.value)) "chown 1000:1000 '$directory'\n" else "chown -hR 1000:1000 '$directory'\n")
            }
        }
        withHelper(instance, image, mounts, listOf("sh", "-c", script)) { helper ->
            if (engine.runHelper(helper, MERGE_TIMEOUT) != 0) {
                throw EngineException("原来的目录没有合并成功，原有文件没有改动：${engine.logs(helper, 3).lines().lastOrNull { it.isNotBlank() } ?: "没有日志输出"}")
            }
        }
    }

    /** 恢复期间占用这份备份，防止同时被删除。 */
    fun <T> using(backup: BackupManifest, block: () -> T): T {
        if (!busy.add(backup.key)) throw EngineException("这份备份正在被使用，请稍后再试")
        try {
            return block()
        } finally {
            busy -= backup.key
        }
    }

    // ── 辅助 ──

    /** 用桌面镜像创建一个不联网的临时容器来读写数据卷；是否启动由 [block] 决定，结束后删除。 */
    private fun <T> withHelper(instance: DesktopInstance, image: String, mounts: List<MountSpec>, command: List<String>, block: (String) -> T): T {
        engine.list(mapOf(LABEL_HELPER to instance.instanceKey)).forEach { engine.remove(it.id) }
        val helper = engine.createHelper(image, command, mounts, mapOf(LABEL_HELPER to instance.instanceKey))
        try {
            return block(helper)
        } finally {
            engine.remove(helper)
        }
    }

    /** 每秒最多回报一次进度；[onBytes] 可以抛出异常来中止。 */
    private fun copy(source: InputStream, output: OutputStream, onBytes: (Long) -> Unit) {
        val buffer = ByteArray(BUFFER)
        var total = 0L
        var reported = 0L
        while (true) {
            val count = try {
                source.read(buffer)
            } catch (ex: IOException) {
                throw EngineException("读取数据中断，请确认 Docker 正常后重试", ex)
            }
            if (count < 0) return
            write { output.write(buffer, 0, count) }
            total += count
            val now = System.nanoTime()
            if (reported == 0L || now - reported > PROGRESS_NANOS) {
                reported = now
                onBytes(total)
            }
        }
    }

    private fun <T> write(block: () -> T): T = try {
        block()
    } catch (ex: IOException) {
        throw EngineException("备份写入失败，请检查存放备份的磁盘空间和权限：${ex.message}", ex)
    }

    private fun erase(directory: Path) {
        if (!Files.exists(directory)) return
        // 说明文件先删：删到一半失败时，剩下的部分不会再被当成可用的备份
        Files.deleteIfExists(directory.resolve(MANIFEST))
        Files.walk(directory).use { stream -> stream.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    /** 解压由引擎读取，进度在读取时回报，每秒最多一次。 */
    private class ProgressStream(source: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(source) {
        private var total = 0L
        private var reported = System.nanoTime()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) total += count
            val now = System.nanoTime()
            if (now - reported > PROGRESS_NANOS) {
                reported = now
                onBytes(total)
            }
            return count
        }
    }

    /** 桌面数据里图片、视频和浏览器缓存居多，高压缩级别只会更慢；停机时间越短越好。 */
    private class FastGzip(output: OutputStream) : GZIPOutputStream(output, BUFFER) {
        init {
            def.setLevel(Deflater.BEST_SPEED)
        }
    }

    companion object {
        const val MANIFEST = "backup.json"
        private const val PARTIAL = ".partial-"
        private const val BUFFER = 1 shl 18
        private const val PROGRESS_NANOS = 1_000_000_000L
        private const val MIN_FREE_BYTES = 1L shl 30
        private val WIPE_TIMEOUT: Duration = Duration.ofMinutes(10)
        private val MERGE_TIMEOUT: Duration = Duration.ofHours(1)
        private val KEY = Regex("\\d{8}-\\d{6}-[0-9a-f]{12}")
        private val KEY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private val DISPLAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val log = LoggerFactory.getLogger(DesktopBackups::class.java)

        private val LABELS = mapOf(
            MountTarget.HOME to "用户数据", MountTarget.SKILLS to "技能目录", MountTarget.DESKTOP to "共享桌面目录",
            MountTarget.DOWNLOADS to "下载目录", MountTarget.CODE to "代码目录",
        )

        fun label(target: String): String = LABELS[target] ?: target

        /** 桌面内路径在数据卷里的位置，与桌面镜像 30-user-setup 建立的链接一致。 */
        internal fun inVolume(target: String): String = if (target == MountTarget.HOME) target else MountTarget.HOME + target

        /** 压缩包里带有目录自身的名字，所以解压到它的上一级。 */
        private fun parentInVolume(target: String): String = inVolume(target).substringBeforeLast('/').ifEmpty { "/" }

        /** 文件名由容器内路径得出，不使用说明文件里的名字，避免被改动后读到别处。 */
        internal fun fileName(target: String): String = target.trim('/').replace('/', '-') + ".tar.gz"

        internal fun readableSize(bytes: Long): String =
            if (bytes >= 1L shl 30) "%.1f GB".format(bytes / (1L shl 30).toDouble()) else "${bytes shr 20} MB"
    }
}
