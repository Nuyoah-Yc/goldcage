package com.scaffold.admin

import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.ContainerFile
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.ContainerSpec
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.EngineInfo
import com.scaffold.modules.desktop.engine.ExecResult
import com.scaffold.modules.desktop.engine.LocalImage
import com.scaffold.modules.desktop.engine.MountSpec
import com.scaffold.modules.desktop.engine.StatsSample
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** 内存版容器引擎：接口测试不创建真实容器，也不会碰到本机正在使用的桌面。 */
@Primary
@Component
class FakeContainerEngine : ContainerEngine {

    val containers = ConcurrentHashMap<String, ContainerSnapshot>()
    val specs = ConcurrentHashMap<String, ContainerSpec>()
    val files = ConcurrentHashMap<String, String>()
    val networks: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val removedVolumes = CopyOnWriteArrayList<String>()

    /** 数据卷内容：卷名 → 文字，备份与恢复测试据此核对。 */
    val volumes = ConcurrentHashMap<String, String>()
    val helpers = ConcurrentHashMap<String, List<MountSpec>>()

    /** 订阅代理容器里运行的程序。 */
    val mihomo = FakeMihomo { id, path -> files["$id:$path"] }

    /** 启动后一直没有就绪的容器，按角色指定。 */
    @Volatile
    var startingRoles: Set<String> = emptySet()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val sequence = AtomicInteger()

    /** 全部桌面共用的网页入口，由 compose.admin.yaml 启动，不算桌面的容器；为空表示没有启动。 */
    @Volatile
    var entry: ContainerSnapshot? = newEntry()

    /** 容器启动后的健康状态；设为 starting 可以让启动停在等待阶段。 */
    @Volatile
    var healthAfterStart = "healthy"

    /** 不为空时，创建容器以此原因失败。 */
    @Volatile
    var createFailure: String? = null

    /** 不为空时，名字以它结尾的容器停不下来。 */
    @Volatile
    var unstoppable: String? = null

    /** 读取数据卷前执行，可以抛出异常或等待，用来模拟备份失败和耗时较长的备份。 */
    @Volatile
    var beforeArchive: () -> Unit = {}

    /** 读取引擎概况前执行，也就是每次刷新状态的开头；可以等待，用来模拟较慢的刷新。 */
    @Volatile
    var beforeInfo: () -> Unit = {}

    /** 查询过的容器标签，用来确认不会逐台查询。 */
    val queries = CopyOnWriteArrayList<Map<String, String?>>()

    @Volatile
    var available = true

    @Volatile
    var loginStatus = "401"

    /** 从桌面里访问公网的结果；断网时 curl 给出 000。 */
    @Volatile
    var networkStatus = "204 0.120"

    fun reset() {
        containers.clear()
        specs.clear()
        files.clear()
        networks.clear()
        removedVolumes.clear()
        queries.clear()
        entry = newEntry()
        volumes.clear()
        helpers.clear()
        mihomo.reset()
        beforeArchive = {}
        beforeInfo = {}
        healthAfterStart = "healthy"
        startingRoles = emptySet()
        createFailure = null
        unstoppable = null
        available = true
        loginStatus = "401"
        networkStatus = "204 0.120"
    }

    /** 直接放入一个容器，用来模拟由启动脚本创建的桌面。 */
    fun put(container: ContainerSnapshot) {
        containers[container.id] = container
    }

    fun newEntry() = ContainerSnapshot(
        id = "entry-${sequence.incrementAndGet()}", name = "goldcage-admin-entry-1", image = "goldcage-admin-entry:1", imageId = "sha256:entry", state = "running",
        labels = mapOf("goldcage.entry" to "goldcage-admin"), networks = setOf("desktop-entry-goldcage-admin"),
    )

    private fun changed() = listeners.forEach { it() }

    private fun requireAvailable() {
        if (!available) throw EngineException("无法连接 Docker，请确认 Docker 已启动")
    }

    override fun info(): EngineInfo {
        requireAvailable()
        beforeInfo()
        return EngineInfo("test", 8, 16L shl 30)
    }

    override fun list(labels: Map<String, String?>): List<ContainerSnapshot> {
        requireAvailable()
        queries += labels
        return (containers.values + listOfNotNull(entry)).filter { item -> labels.all { (key, value) -> item.labels.containsKey(key) && (value == null || item.labels[key] == value) } }
    }

    override fun image(name: String): LocalImage? {
        requireAvailable()
        val desktop = mapOf("org.opencontainers.image.title" to "GoldCage")
        return when {
            name == "goldcage-desktop:3" -> LocalImage("sha256:desktop3", desktop + ("goldcage.desktop.hardware" to "1"))
            name == "goldcage-desktop:2" -> LocalImage("sha256:desktop2", desktop)
            name == "nginx:latest" -> LocalImage("sha256:other", emptyMap())
            "sing-box" in name -> LocalImage("sha256:gateway", emptyMap())
            "zerotier" in name -> LocalImage("sha256:zerotier", emptyMap())
            "mihomo" in name -> LocalImage("sha256:proxy", emptyMap())
            else -> null
        }
    }

    /** 与真实镜像一致：用 Compose 构建的桌面镜像自带项目名和服务名标签，用它创建的容器都会继承。 */
    private fun imageLabels(image: String): Map<String, String> =
        if (image.startsWith("goldcage-desktop")) mapOf("com.docker.compose.project" to "legacy", "com.docker.compose.service" to "desktop") else emptyMap()

    override fun pull(image: String, onProgress: (Int) -> Unit) = onProgress(100)

    override fun create(spec: ContainerSpec): String {
        requireAvailable()
        createFailure?.let { throw EngineException(it) }
        val id = "fake-${sequence.incrementAndGet()}"
        specs[id] = spec
        spec.files.forEach { files["$id:${it.path}"] = it.content }
        spec.mounts.filter { it.volume }.forEach { volumes.putIfAbsent(it.source, "") }
        containers[id] = ContainerSnapshot(
            id = id, name = spec.name, image = spec.image, imageId = imageId(spec.image).orEmpty(), state = "created",
            hostname = spec.hostname.orEmpty(), networkMode = spec.networkMode, memoryBytes = spec.memoryBytes ?: 0, nanoCpus = spec.nanoCpus ?: 0,
            env = spec.env, labels = imageLabels(spec.image) + spec.labels, mounts = spec.mounts.associate { it.target to it.source },
        )
        changed()
        return id
    }

    override fun start(id: String) {
        containers.computeIfPresent(id) { _, item -> if (item.running) item else item.copy(state = "running", health = if (item.labels["goldcage.desktop.role"] in startingRoles) "starting" else healthAfterStart, startedAt = Instant.now()) }
            ?: throw EngineException("启动容器失败：容器不存在")
        if (isMihomo(id)) mihomo.start(id)
        changed()
    }

    override fun stop(id: String, timeout: Duration) {
        unstoppable?.let { if (containers[id]?.name?.endsWith(it) == true) throw EngineException("停止容器失败：没有响应") }
        containers.computeIfPresent(id) { _, item -> if (item.running) item.copy(state = "exited", health = null, exitCode = 0) else item }
        changed()
    }

    override fun remove(id: String) {
        if (helpers.remove(id) != null) return
        containers.remove(id)
        changed()
    }

    override fun ensureNetwork(name: String, labels: Map<String, String>) {
        networks += name
    }

    /** 与 Docker 一致：还有容器连着的网络不能删除。 */
    override fun removeNetwork(name: String) {
        if (name in entry?.networks.orEmpty()) throw EngineException("删除网络失败：network $name has active endpoints")
        networks -= name
    }

    @Synchronized
    override fun connectNetwork(network: String, container: String) {
        if (network !in networks) throw EngineException("接入网络失败：network $network not found")
        entry = entry?.takeIf { it.id == container }?.let { it.copy(networks = it.networks + network) } ?: entry
        changed()
    }

    @Synchronized
    override fun disconnectNetwork(network: String, container: String) {
        entry = entry?.takeIf { it.id == container }?.let { it.copy(networks = it.networks - network) } ?: entry
    }

    override fun removeVolume(name: String) {
        removedVolumes += name
        volumes.remove(name)
    }

    override fun readFile(id: String, path: String): ByteArray? =
        (if (isMihomo(id) && path.endsWith("/subscription.yaml")) mihomo.subscription(id) else files["$id:$path"])?.toByteArray()

    override fun writeFiles(id: String, files: List<ContainerFile>) = files.forEach { this.files["$id:${it.path}"] = it.content }

    /** 已经在运行的容器变为就绪。 */
    fun finishStarting() {
        startingRoles = emptySet()
        containers.replaceAll { _, item -> if (item.running && item.health == "starting") item.copy(health = "healthy") else item }
        changed()
    }

    override fun logs(id: String, tail: Int): String = "2026-12-25T00:00:00.000000000Z [init] 测试日志 ${containers[id]?.name}\n"

    private fun isMihomo(id: String) = "mihomo" in specs[id]?.image.orEmpty()

    override fun exec(id: String, command: List<String>, user: String?, timeout: Duration): ExecResult {
        val text = when {
            isMihomo(id) && containers[id]?.running != true -> throw EngineException("容器没有在运行")
            isMihomo(id) && command.first() == "mv" -> "".also { files["$id:${command[3]}"] = files.remove("$id:${command[2]}")!! }
            isMihomo(id) && command.first() == "rm" -> "".also { files.remove("$id:${command[2]}") }
            isMihomo(id) -> mihomo.exec(id, command)
            "http://127.0.0.1:3000/" in command -> loginStatus
            command.last().startsWith("https://") -> networkStatus
            else -> return ExecResult(0, screenshot(), "")
        }
        return ExecResult(0, text.toByteArray(), "")
    }

    private fun screenshot(): ByteArray {
        val width = 1280
        val height = 720
        val buffer = ByteBuffer.allocate(100 + width * height * 4)
        listOf(100, 7, 2, 24, width, height, 0, 0, 32, 0, 32, 32, width * 4, 5, 0xff0000, 0xff00, 0xff, 8, 0, 0, width, height, 0, 0, 0).forEach(buffer::putInt)
        return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(buffer.array()) } }.toByteArray()
    }

    override fun directoryExists(image: String, path: String): Boolean = false

    override fun createHelper(image: String, command: List<String>, mounts: List<MountSpec>, labels: Map<String, String>): String =
        "helper-${sequence.incrementAndGet()}".also {
            helpers[it] = mounts
            if ("zerotier-idtool" in command) files["$it:${command.last()}"] = newIdentity()
        }

    /** 格式与 zerotier-idtool generate 的结果一致：设备 ID、类型、公钥、私钥。 */
    private fun newIdentity(): String {
        fun hex(length: Int) = String(CharArray(length) { "0123456789abcdef".random() })
        return "a${hex(9)}:0:${hex(128)}:${hex(128)}\n"
    }

    /** 操作数据卷的临时容器只有两种用途：清空挂在 /config 的数据卷，或把 /import 下的旧目录合并进 /data。 */
    override fun runHelper(id: String, timeout: Duration): Int {
        val mounts = helpers.getValue(id)
        mounts.singleOrNull { it.target == "/config" }?.let { volumes[it.source] = "" }
        mounts.singleOrNull { it.target == "/data" }?.let { data ->
            val old = mounts.filter { it.target.startsWith("/import/") }.map { volumes[it.source].orEmpty() }
            volumes[data.source] = (listOf(volumes[data.source].orEmpty()) + old).filter { it.isNotEmpty() }.joinToString("+")
        }
        return 0
    }

    override fun volumes(): Set<String> = volumes.keys.toSet()

    override fun openArchive(id: String, path: String): InputStream {
        beforeArchive()
        val volume = helpers.getValue(id).single { it.target == path }.source
        return "$path=${volumes[volume].orEmpty()}".byteInputStream()
    }

    override fun extractArchive(id: String, directory: String, tar: InputStream) {
        val (path, content) = GZIPInputStream(tar).readAllBytes().toString(Charsets.UTF_8).split("=", limit = 2)
        val expected = if (path == "/config") "/" else "/config" + path.substringBeforeLast('/')
        check(expected == directory) { "解压位置不对：$directory" }
        val volume = helpers.getValue(id).single { it.target == "/config" }.source
        volumes[volume] = listOf(volumes[volume].orEmpty(), content).filter { it.isNotEmpty() }.joinToString("+")
    }

    override fun watchEvents(onEvent: () -> Unit, onClosed: () -> Unit): Closeable {
        listeners += onEvent
        return Closeable { listeners -= onEvent }
    }

    override fun watchStats(id: String, onSample: (StatsSample) -> Unit, onClosed: () -> Unit): Closeable {
        val at = Instant.now()
        onSample(StatsSample(at, 0.5, 100, 1000, 0, 0))
        onSample(StatsSample(at.plusSeconds(1), 2.0, 400, 1000, 2048, 1024))
        return Closeable { }
    }
}
