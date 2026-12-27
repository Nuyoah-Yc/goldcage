package com.scaffold.modules.desktop.engine

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.dockerjava.api.DockerClient
import com.github.dockerjava.api.async.ResultCallback
import com.github.dockerjava.api.exception.ConflictException
import com.github.dockerjava.api.exception.DockerException
import com.github.dockerjava.api.exception.NotFoundException
import com.github.dockerjava.api.exception.NotModifiedException
import com.github.dockerjava.api.model.Capability
import com.github.dockerjava.api.model.Device
import com.github.dockerjava.api.model.Event
import com.github.dockerjava.api.model.EventType
import com.github.dockerjava.api.model.Frame
import com.github.dockerjava.api.model.HealthCheck
import com.github.dockerjava.api.model.HostConfig
import com.github.dockerjava.api.model.LogConfig
import com.github.dockerjava.api.model.Mount
import com.github.dockerjava.api.model.MountType
import com.github.dockerjava.api.model.PullResponseItem
import com.github.dockerjava.api.model.RestartPolicy
import com.github.dockerjava.api.model.Statistics
import com.github.dockerjava.api.model.StreamType
import com.github.dockerjava.core.DefaultDockerClientConfig
import com.github.dockerjava.core.DockerClientImpl
import com.github.dockerjava.transport.DockerHttpClient
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 通过 Docker Engine API 管理容器。默认连接本机引擎：Windows 用命名管道，其他系统用 /var/run/docker.sock；
 * 需要连接别处时用 `scaffold.desktop.docker-host` 指定。首次使用时才建立连接，没有 Docker 也不影响后端启动。
 */
@Component
class DockerContainerEngine(
    @Value("\${scaffold.desktop.docker-host:}") private val dockerHost: String,
) : ContainerEngine, DisposableBean {

    private class Connection(val client: DockerClient, val http: DockerHttpClient)

    private val connection = lazy { connect() }
    private val client: DockerClient get() = connection.value.client
    private val json = ObjectMapper()

    /** 同时读取多个容器的详情；限制并发，避免桌面多时挤占采样和操作的连接。 */
    private val inspectors = Executors.newFixedThreadPool(8, Thread.ofVirtual().name("desktop-inspect-", 0).factory())

    private fun connect(): Connection {
        val config = DefaultDockerClientConfig.createDefaultConfigBuilder()
            .apply { if (dockerHost.isNotBlank()) withDockerHost(dockerHost.trim()) }
            .build()
        val http = ZerodepDockerHttpClient.Builder()
            .dockerHost(config.dockerHost)
            .sslConfig(config.sslConfig)
            // 每台运行中的桌面占用两条采样连接，另有事件、日志和并发操作
            .maxConnections(200)
            .connectionTimeout(Duration.ofSeconds(5))
            .build()
        return Connection(DockerClientImpl.getInstance(config, http), http)
    }

    override fun destroy() {
        inspectors.shutdownNow()
        if (connection.isInitialized()) client.close()
    }

    override fun info(): EngineInfo = call("读取 Docker 信息") {
        val info = client.infoCmd().exec()
        EngineInfo(info.serverVersion ?: "", info.ncpu ?: 0, info.memTotal ?: 0)
    }

    override fun list(labels: Map<String, String?>): List<ContainerSnapshot> = call("查询容器") {
        client.listContainersCmd()
            .withShowAll(true)
            .withFilter("label", labels.map { (key, value) -> if (value == null) key else "$key=$value" })
            .exec()
            .map { inspectors.submit(Callable { inspect(it.id) }) }
            .mapNotNull {
                try {
                    it.get()
                } catch (ex: ExecutionException) {
                    throw ex.cause ?: ex
                }
            }
    }

    /**
     * 读取容器详情；列出后又被删除的返回 null。
     * 直接解析原始 JSON：docker-java 的模型不认识新版 Docker 返回的部分取值（如能力名 CAP_NET_ADMIN），会整个解析失败。
     */
    private fun inspect(id: String): ContainerSnapshot? {
        val request = DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.GET).path("/containers/$id/json").build()
        connection.value.http.execute(request).use { response ->
            if (response.statusCode == 404) return null
            val body = response.body.readAllBytes()
            if (response.statusCode != 200) throw EngineException("读取容器失败：${readable(body.toString(Charsets.UTF_8))}")
            return snapshotOf(json.readTree(body))
        }
    }

    private fun snapshotOf(item: JsonNode): ContainerSnapshot {
        val state = item.path("State")
        val config = item.path("Config")
        val host = item.path("HostConfig")
        return ContainerSnapshot(
            id = item.path("Id").asText(),
            name = item.path("Name").asText().removePrefix("/"),
            image = config.path("Image").asText(),
            imageId = item.path("Image").asText(),
            state = state.path("Status").asText("unknown"),
            health = state.path("Health").path("Status").asText("").takeUnless { it.isEmpty() || it == "none" },
            exitCode = state.path("ExitCode").takeIf { it.isNumber }?.asInt(),
            error = state.path("Error").asText("").takeIf { it.isNotBlank() }?.let(::readable),
            startedAt = instantOf(state.path("StartedAt").asText("")),
            hostname = config.path("Hostname").asText(""),
            networkMode = host.path("NetworkMode").asText(""),
            memoryBytes = host.path("Memory").asLong(),
            nanoCpus = host.path("NanoCpus").asLong(),
            env = config.path("Env").associate { it.asText().substringBefore('=') to it.asText().substringAfter('=', "") },
            labels = config.path("Labels").properties().associate { it.key to it.value.asText() },
            // 取配置中的映射而不是当前生效的，已停止的容器也能看到
            ports = host.path("PortBindings").properties().mapNotNull { (port, bindings) ->
                val binding = bindings.firstOrNull() ?: return@mapNotNull null
                val hostPort = binding.path("HostPort").asText("").toIntOrNull() ?: return@mapNotNull null
                port.substringBefore('/').toInt() to PortMapping(binding.path("HostIp").asText(""), hostPort)
            }.toMap(),
            networks = item.path("NetworkSettings").path("Networks").properties().map { it.key }.toSet(),
            mounts = item.path("Mounts").associate { mount ->
                mount.path("Destination").asText() to mount.path("Name").asText("").ifEmpty { mount.path("Source").asText("") }
            },
        )
    }

    /** 只查这一个镜像：列出本机全部镜像要逐个统计，镜像多时很慢。 */
    override fun image(name: String): LocalImage? = call("查询镜像") {
        try {
            val image = client.inspectImageCmd(name).exec()
            LocalImage(checkNotNull(image.id) { "镜像信息缺少 ID" }, image.config?.labels.orEmpty())
        } catch (_: NotFoundException) {
            null
        }
    }

    override fun pull(image: String, onProgress: (Int) -> Unit): Unit = call("拉取镜像 $image") {
        val layers = ConcurrentHashMap<String, Pair<Long, Long>>()
        val percent = AtomicInteger()
        val failure = AtomicReference<String>()
        val finished = CountDownLatch(1)
        val callback = object : ResultCallback.Adapter<PullResponseItem>() {
            override fun onNext(item: PullResponseItem) {
                // 开始下载后才出的错，Docker 仍返回成功状态，原因只写在进度里
                item.errorDetail?.message?.let(failure::set)
                val total = item.progressDetail?.total ?: return
                layers[item.id ?: return] = (item.progressDetail?.current ?: 0L) to total
                val sum = layers.values.sumOf { it.second }
                if (sum > 0) percent.set((layers.values.sumOf { it.first } * 100 / sum).toInt().coerceIn(0, 100))
            }

            /** 下载完成和连接出错最后都会走到这里。 */
            override fun close() {
                super.close()
                finished.countDown()
            }
        }
        client.pullImageCmd(withTag(image)).exec(callback)
        callback.use {
            val deadline = System.nanoTime() + PULL_TIMEOUT.toNanos()
            // 下载卡住时没有进度事件，也要按时回报，调用方才能及时中止。
            // 不能用 awaitCompletion(1, SECONDS)：它等不到结果也会关闭连接，超过一秒的下载都会被中断，还当成已完成
            while (!finished.await(1, TimeUnit.SECONDS)) {
                if (System.nanoTime() > deadline) throw EngineException("拉取镜像 $image 超时，请检查网络或 Docker 的代理设置")
                onProgress(percent.get())
            }
            // 连接出错时在这里抛出
            callback.awaitCompletion()
        }
        failure.get()?.let { throw EngineException("拉取镜像 $image 失败：${readable(it)}") }
    }

    override fun create(spec: ContainerSpec): String = call("创建容器") {
        val host = HostConfig.newHostConfig()
            .withNetworkMode(spec.networkMode)
            .withRestartPolicy(RestartPolicy.unlessStoppedRestart())
            // Docker 默认不限制日志大小，长期运行会占满磁盘。不放进 ContainerSpec，避免已有桌面因此被提示需要重启
            .withLogConfig(LogConfig(LogConfig.LoggingType.JSON_FILE, mapOf("max-size" to "10m", "max-file" to "3")))
            .withMounts(spec.mounts.map(::mountOf))
        if (spec.capAdd.isNotEmpty()) host.withCapAdd(*spec.capAdd.map(Capability::valueOf).toTypedArray())
        if (spec.devices.isNotEmpty()) host.withDevices(spec.devices.map { Device("rwm", it, it) })
        if (spec.extraHosts.isNotEmpty()) host.withExtraHosts(*spec.extraHosts.toTypedArray())
        if (spec.tmpfs.isNotEmpty()) host.withTmpFs(spec.tmpfs)
        if (spec.securityOpts.isNotEmpty()) host.withSecurityOpts(spec.securityOpts)
        spec.shmBytes?.let(host::withShmSize)
        spec.memoryBytes?.let(host::withMemory)
        spec.nanoCpus?.let(host::withNanoCPUs)

        val command = client.createContainerCmd(spec.image)
            .withName(spec.name)
            .withHostConfig(host)
            .withEnv(spec.env.map { (key, value) -> "$key=$value" })
            .withLabels(spec.labels)
        if (spec.aliases.isNotEmpty()) command.withAliases(spec.aliases)
        spec.hostname?.let(command::withHostName)
        spec.entrypoint?.let { command.withEntrypoint(it) }
        spec.health?.let {
            command.withHealthcheck(
                HealthCheck().withTest(it.test).withInterval(it.interval.toNanos()).withTimeout(it.timeout.toNanos())
                    .withRetries(it.retries).withStartPeriod(it.startPeriod.toNanos())
            )
        }
        val id = command.exec().id
        if (spec.files.isNotEmpty()) {
            try {
                client.copyArchiveToContainerCmd(id).withRemotePath("/").withTarInputStream(ByteArrayInputStream(tarOf(spec.files))).exec()
            } catch (ex: RuntimeException) {
                // 缺少配置文件的容器不能留下，否则下次会被当成可用的容器启动
                remove(id)
                throw ex
            }
        }
        id
    }

    /** 只写入文件本身；上级目录不存在时引擎会自动创建，已存在的目录权限不变。 */
    private fun tarOf(files: List<ContainerFile>): ByteArray {
        val buffer = ByteArrayOutputStream()
        TarArchiveOutputStream(buffer).use { tar ->
            for (file in files) {
                val bytes = file.content.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(file.path.removePrefix("/")).apply {
                    size = bytes.size.toLong()
                    mode = file.mode
                })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return buffer.toByteArray()
    }

    override fun start(id: String): Unit = call("启动容器") {
        limitProcesses(id)
        try {
            client.startContainerCmd(id).exec()
        } catch (_: NotModifiedException) {
            // 已在运行
        }
    }

    /**
     * Docker 默认不限制进程数，一台桌面里的程序失控会耗尽整台宿主机的进程号，拖垮其他桌面和 Docker 本身。
     * 每次启动时设置而不是创建时：现有的桌面不用重建也会生效，也不会因此提示需要重启。
     */
    private fun limitProcesses(id: String) {
        val request = DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.POST).path("/containers/$id/update")
            .putHeader("Content-Type", "application/json").bodyBytes(*"""{"PidsLimit":$MAX_PROCESSES}""".toByteArray()).build()
        connection.value.http.execute(request).use { response ->
            // 少数系统不支持这项限制，不影响使用
            if (response.statusCode != 200) log.warn("没能限制容器 {} 的进程数：{}", id.take(12), readable(response.body.readAllBytes().toString(Charsets.UTF_8)))
        }
    }

    override fun stop(id: String, timeout: Duration): Unit = call("停止容器") {
        try {
            client.stopContainerCmd(id).withTimeout(timeout.toSeconds().toInt()).exec()
        } catch (_: NotModifiedException) {
            // 已停止
        } catch (_: NotFoundException) {
            // 已删除
        }
    }

    override fun remove(id: String): Unit = call("删除容器") {
        try {
            client.removeContainerCmd(id).withForce(true).withRemoveVolumes(true).exec()
        } catch (_: NotFoundException) {
            // 已删除
        }
    }

    override fun ensureNetwork(name: String, labels: Map<String, String>): Unit = call("创建网络") {
        try {
            client.inspectNetworkCmd().withNetworkId(name).exec()
        } catch (_: NotFoundException) {
            client.createNetworkCmd().withName(name).withDriver("bridge").withLabels(labels).exec()
        }
    }

    override fun removeNetwork(name: String): Unit = call("删除网络") {
        try {
            client.removeNetworkCmd(name).exec()
        } catch (_: NotFoundException) {
            // 已删除
        }
    }

    override fun connectNetwork(network: String, container: String): Unit = call("接入网络 $network") {
        try {
            client.connectToNetworkCmd().withNetworkId(network).withContainerId(container).exec()
        } catch (ex: DockerException) {
            // 启动桌面和定期检查可能同时接入
            if ("already exists in network" !in ex.message.orEmpty()) throw ex
        }
    }

    override fun disconnectNetwork(network: String, container: String): Unit = call("离开网络 $network") {
        try {
            client.disconnectFromNetworkCmd().withNetworkId(network).withContainerId(container).withForce(true).exec()
        } catch (_: NotFoundException) {
            // 网络或容器已删除
        } catch (ex: DockerException) {
            if ("is not connected to" !in ex.message.orEmpty()) throw ex
        }
    }

    override fun volumes(): Set<String> = call("查询数据卷") {
        client.listVolumesCmd().exec().volumes.orEmpty().map { it.name }.toSet()
    }

    override fun removeVolume(name: String): Unit = call("删除数据卷 $name") {
        try {
            client.removeVolumeCmd(name).exec()
        } catch (_: NotFoundException) {
            // 已删除
        } catch (ex: ConflictException) {
            throw EngineException("数据卷 $name 正被其他容器使用，没有删除", ex)
        }
    }

    override fun readFile(id: String, path: String): ByteArray? = call("读取容器文件") {
        try {
            client.copyArchiveFromContainerCmd(id, path).exec().use { stream ->
                TarArchiveInputStream(stream).use { tar ->
                    generateSequence { tar.nextEntry }.firstOrNull { it.isFile }?.let { tar.readAllBytes() }
                }
            }
        } catch (_: NotFoundException) {
            null
        }
    }

    override fun writeFiles(id: String, files: List<ContainerFile>): Unit = call("写入容器文件") {
        client.copyArchiveToContainerCmd(id).withRemotePath("/").withTarInputStream(ByteArrayInputStream(tarOf(files))).exec()
    }

    override fun logs(id: String, tail: Int): String = call("读取日志") {
        val buffer = ByteArrayOutputStream()
        val callback = collector { buffer.write(it.payload) }
        client.logContainerCmd(id).withStdOut(true).withStdErr(true).withTimestamps(true).withTail(tail).exec(callback)
        callback.use { it.awaitCompletion(10, TimeUnit.SECONDS) }
        buffer.toString(Charsets.UTF_8)
    }

    override fun exec(id: String, command: List<String>, user: String?, timeout: Duration): ExecResult = call("在容器内执行命令") {
        val create = client.execCreateCmd(id).withAttachStdout(true).withAttachStderr(true).withCmd(*command.toTypedArray())
        user?.let(create::withUser)
        val execId = create.exec().id
        val output = ByteArrayOutputStream()
        val error = ByteArrayOutputStream()
        val callback = collector { (if (it.streamType == StreamType.STDERR) error else output).write(it.payload) }
        client.execStartCmd(execId).exec(callback)
        if (!callback.use { it.awaitCompletion(timeout.toMillis(), TimeUnit.MILLISECONDS) }) {
            throw EngineException("容器内的命令超过 ${timeout.toSeconds()} 秒没有完成")
        }
        ExecResult(client.inspectExecCmd(execId).exec().exitCodeLong?.toInt() ?: -1, output.toByteArray(), error.toString(Charsets.UTF_8))
    }

    private fun collector(onFrame: (Frame) -> Unit) = object : ResultCallback.Adapter<Frame>() {
        override fun onNext(frame: Frame) = onFrame(frame)
    }

    private fun mountOf(mount: MountSpec) =
        Mount().withType(if (mount.volume) MountType.VOLUME else MountType.BIND).withSource(mount.source).withTarget(mount.target)

    override fun createHelper(image: String, command: List<String>, mounts: List<MountSpec>, labels: Map<String, String>): String = call("创建临时容器") {
        client.createContainerCmd(image)
            .withEntrypoint(command)
            .withLabels(labels)
            .withHostConfig(HostConfig.newHostConfig().withNetworkMode("none").withMounts(mounts.map(::mountOf)))
            .exec().id
    }

    override fun runHelper(id: String, timeout: Duration): Int = call("运行临时容器") {
        client.startContainerCmd(id).exec()
        client.waitContainerCmd(id).start().awaitStatusCode(timeout.toSeconds(), TimeUnit.SECONDS)
    }

    /** 直接使用底层响应：关闭时立即断开。docker-java 返回的流会先读完剩余内容，中途放弃一次几 GB 的备份也要等很久。 */
    override fun openArchive(id: String, path: String): InputStream = call("读取数据") {
        val request = DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.GET)
            .path("/containers/$id/archive?path=${URLEncoder.encode(path, Charsets.UTF_8)}").build()
        val response = connection.value.http.execute(request)
        if (response.statusCode != 200) {
            val message = response.use { it.body.readAllBytes().toString(Charsets.UTF_8) }
            throw EngineException("读取 $path 失败：${readable(message)}")
        }
        object : FilterInputStream(response.body) {
            override fun close() = response.close()
        }
    }

    override fun extractArchive(id: String, directory: String, tar: InputStream): Unit = call("写入数据") {
        client.copyArchiveToContainerCmd(id).withRemotePath(directory).withTarInputStream(tar).exec()
    }

    override fun watchEvents(onEvent: () -> Unit, onClosed: () -> Unit): Closeable = call("订阅容器事件") {
        client.eventsCmd().withEventTypeFilter(EventType.CONTAINER).exec(watcher<Event>(onClosed) { event ->
            // 健康检查和面板自身会不断产生 exec 事件，与状态变化无关
            if (event.action?.startsWith("exec_") != true) onEvent()
        })
    }

    override fun watchStats(id: String, onSample: (StatsSample) -> Unit, onClosed: () -> Unit): Closeable = call("订阅资源采样") {
        client.statsCmd(id).exec(watcher<Statistics>(onClosed) { sampleOf(it)?.let(onSample) })
    }

    private fun <T> watcher(onClosed: () -> Unit, onItem: (T) -> Unit) = object : ResultCallback.Adapter<T>() {
        private val closed = AtomicBoolean()

        override fun onNext(item: T) = onItem(item)

        override fun onError(throwable: Throwable) {
            log.debug("Docker 订阅中断：{}", throwable.message)
            super.onError(throwable)
        }

        override fun close() {
            super.close()
            if (closed.compareAndSet(false, true)) onClosed()
        }
    }

    /** 第一帧没有上一次的 CPU 累计值，无法计算使用率。 */
    private fun sampleOf(stats: Statistics): StatsSample? {
        val cpu = stats.cpuStats ?: return null
        val previous = stats.preCpuStats ?: return null
        val memory = stats.memoryStats ?: return null
        val used = (cpu.cpuUsage?.totalUsage ?: return null) - (previous.cpuUsage?.totalUsage ?: return null)
        val elapsed = (cpu.systemCpuUsage ?: return null) - (previous.systemCpuUsage ?: return null)
        if (elapsed <= 0 || used < 0) return null
        val networks = stats.networks.orEmpty().values
        return StatsSample(
            at = Instant.now(),
            cpuCores = used.toDouble() / elapsed * (cpu.onlineCpus ?: 1),
            // 与 docker stats 一致：不计入可随时回收的文件缓存
            memoryBytes = ((memory.usage ?: return null) - (memory.stats?.inactiveFile ?: 0)).coerceAtLeast(0),
            memoryLimitBytes = memory.limit ?: 0,
            rxBytes = networks.sumOf { it.rxBytes ?: 0 },
            txBytes = networks.sumOf { it.txBytes ?: 0 },
        )
    }

    /** 把引擎错误统一换成可以直接展示的说明；原始异常保留在 cause 中。 */
    private fun <T> call(action: String, block: () -> T): T = try {
        block()
    } catch (ex: EngineException) {
        throw ex
    } catch (ex: DockerException) {
        throw EngineException("${action}失败：${readable(ex.message)}", ex)
    } catch (ex: InterruptedException) {
        Thread.currentThread().interrupt()
        throw EngineException("${action}被中断", ex)
    } catch (ex: RuntimeException) {
        // 传输层把连接失败包装成 RuntimeException；其他运行时异常是程序错误，原样抛出
        val causes = generateSequence<Throwable>(ex) { it.cause }.toList()
        if (causes.any { it is JsonProcessingException }) throw EngineException("${action}失败：无法识别 Docker 返回的内容", ex)
        if (causes.none { it is IOException }) throw ex
        throw EngineException("无法连接 Docker，请确认 Docker 已启动", ex)
    }

    companion object {
        private val log = LoggerFactory.getLogger(DockerContainerEngine::class.java)
        private val PULL_TIMEOUT: Duration = Duration.ofMinutes(15)

        /** 线程也计算在内：刚启动的桌面约 540 个，编译大型项目时几千个。与根目录 compose.yaml 的 pids_limit 一致。 */
        private const val MAX_PROCESSES = 16_384
        private val ERROR_BODY = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        private val STATUS_PREFIX = Regex("^Status \\d+: ")
        private val HOST_PATH_ERROR = Regex("(?:CreateFile|GetFileAttributesEx|mkdir) (.+?): ")
        private val PORT_IN_USE = Regex("(?:0\\.0\\.0\\.0|127\\.0\\.0\\.1|\\[?::]?):(\\d+)")

        /** 不写标签时 Docker 会把仓库里的全部标签都拉下来，补成 latest。 */
        internal fun withTag(image: String): String = if ('@' in image || ':' in image.substringAfterLast('/')) image else "$image:latest"

        private fun instantOf(value: String): Instant? =
            runCatching { Instant.parse(value) }.getOrNull()?.takeIf { it.epochSecond > 0 }

        /** Docker 的错误形如 `Status 500: {"message":"..."}`，只取其中的说明，常见问题换成中文。 */
        internal fun readable(message: String?): String {
            val text = message?.let { ERROR_BODY.find(it)?.groupValues?.get(1)?.replace("\\\"", "\"") ?: it }?.replaceFirst(STATUS_PREFIX, "")?.trim().orEmpty()
            return when {
                "port is already allocated" in text || "ports are not available" in text || "address already in use" in text ->
                    "端口 ${PORT_IN_USE.find(text)?.groupValues?.get(1) ?: ""} 已被其他程序占用，请换一个端口".replace("  ", " ")
                "bind source path does not exist" in text -> "宿主机目录不存在：${text.substringAfter("does not exist:").trim()}"
                // Docker Desktop 打不开宿主机目录时返回 Windows 的原始错误，如 CreateFile D:\data: The device is not ready.
                HOST_PATH_ERROR.containsMatchIn(text) -> "宿主机目录无法使用：${HOST_PATH_ERROR.find(text)!!.groupValues[1]}，请确认磁盘和目录存在"
                "No such image" in text -> "本机没有所需的镜像"
                "toomanyrequests" in text -> "镜像仓库限制了匿名下载次数，请稍后再试，或先在本机执行 docker login"
                else -> text.ifEmpty { "未知错误" }
            }
        }
    }
}
