package com.scaffold.modules.desktop.engine

import java.io.Closeable
import java.io.InputStream
import java.time.Duration
import java.time.Instant

/** 容器引擎无法连接，或执行某项操作失败；[message] 可以直接展示给用户。 */
class EngineException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * 引擎概况。
 *
 * @property version Docker 版本
 * @property cpus 可用 CPU 核数
 * @property memoryBytes 可用内存字节数
 */
data class EngineInfo(val version: String, val cpus: Int, val memoryBytes: Long)

/**
 * 容器的当前状态与配置，取自引擎的检查结果。
 *
 * @property image 创建时使用的镜像引用
 * @property imageId 创建时使用的镜像 ID
 * @property state 运行状态：created、running、restarting、paused、exited、dead
 * @property health 健康检查结果：starting、healthy、unhealthy；未配置健康检查时为 null
 * @property ports 端口映射，键为容器端口
 * @property networks 已接入的网络名称
 * @property mounts 挂载，键为容器内路径，值为数据卷名或宿主机路径
 */
data class ContainerSnapshot(
    val id: String,
    val name: String,
    val image: String,
    val imageId: String,
    val state: String,
    val health: String? = null,
    val exitCode: Int? = null,
    val error: String? = null,
    val startedAt: Instant? = null,
    val hostname: String = "",
    val networkMode: String = "",
    val memoryBytes: Long = 0,
    val nanoCpus: Long = 0,
    val env: Map<String, String> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val ports: Map<Int, PortMapping> = emptyMap(),
    val networks: Set<String> = emptySet(),
    val mounts: Map<String, String> = emptyMap(),
) {
    val running: Boolean get() = state == "running"
    val healthy: Boolean get() = running && health == "healthy"
}

data class PortMapping(val hostIp: String, val hostPort: Int)

/** 本机镜像；[labels] 用来识别是否为桌面镜像。 */
data class LocalImage(val id: String, val labels: Map<String, String>)

/** 挂载：[source] 为数据卷名或宿主机绝对路径。 */
data class MountSpec(val source: String, val target: String) {
    val volume: Boolean get() = isVolumeName(source)
}

/** 创建后、启动前写入容器的文件；[path] 为绝对路径。 */
data class ContainerFile(val path: String, val content: String, val mode: Int = 0b110_100_100)

data class HealthSpec(val test: List<String>, val interval: Duration, val timeout: Duration, val retries: Int, val startPeriod: Duration = Duration.ZERO)

/** 创建容器所需的全部参数，也用来计算配置摘要；[aliases] 是容器在所属网络里的别名。 */
data class ContainerSpec(
    val name: String,
    val image: String,
    val hostname: String? = null,
    val entrypoint: List<String>? = null,
    val env: Map<String, String> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val networkMode: String,
    val aliases: List<String> = emptyList(),
    val capAdd: List<String> = emptyList(),
    val devices: List<String> = emptyList(),
    val extraHosts: List<String> = emptyList(),
    val mounts: List<MountSpec> = emptyList(),
    val tmpfs: Map<String, String> = emptyMap(),
    val shmBytes: Long? = null,
    val memoryBytes: Long? = null,
    val nanoCpus: Long? = null,
    val securityOpts: List<String> = emptyList(),
    val health: HealthSpec? = null,
    val files: List<ContainerFile> = emptyList(),
)

/** 一次资源采样；累计值由调用方换算成速率。 */
data class StatsSample(
    val at: Instant,
    /** 使用的 CPU 核数，如 1.5 表示占满一个半核 */
    val cpuCores: Double,
    val memoryBytes: Long,
    val memoryLimitBytes: Long,
    val rxBytes: Long,
    val txBytes: Long,
)

/** 容器内命令的结果；[output] 为标准输出原始内容。 */
class ExecResult(val exitCode: Int, val output: ByteArray, val error: String) {
    val text: String get() = output.toString(Charsets.UTF_8)
}

/**
 * 远程桌面用到的容器引擎能力。生产实现为 [DockerContainerEngine]，测试使用内存实现。
 * 除特别说明外，引擎不可用或操作失败时抛出 [EngineException]。
 */
interface ContainerEngine {

    fun info(): EngineInfo

    /** 列出带有指定标签的容器（含已停止的），值为 null 时只要求标签存在。 */
    fun list(labels: Map<String, String?>): List<ContainerSnapshot>

    /** 本机镜像；没有该镜像时为 null。 */
    fun image(name: String): LocalImage?

    fun imageId(name: String): String? = image(name)?.id

    /** 拉取镜像，[onProgress] 接收 0–100 的进度，约每秒调用一次；从中抛出异常可以中止拉取。 */
    fun pull(image: String, onProgress: (Int) -> Unit)

    /** 创建容器并写入 [ContainerSpec.files]，返回容器 ID；不启动。 */
    fun create(spec: ContainerSpec): String

    /** 启动容器，并限制它最多能创建的进程和线程数；已在运行时不报错。 */
    fun start(id: String)

    /** 停止容器；已停止或不存在时不报错。 */
    fun stop(id: String, timeout: Duration)

    /** 强制删除容器及其匿名卷；不存在时不报错。 */
    fun remove(id: String)

    fun ensureNetwork(name: String, labels: Map<String, String>)

    /** 删除网络；不存在时不报错。 */
    fun removeNetwork(name: String)

    /** 把已有的容器接入网络，不影响它现有的连接；已接入时不报错。 */
    fun connectNetwork(network: String, container: String)

    /** 让容器离开网络；没有接入时不报错。 */
    fun disconnectNetwork(network: String, container: String)

    /** 本机全部数据卷的名称。 */
    fun volumes(): Set<String>

    /** 删除数据卷；不存在时不报错。 */
    fun removeVolume(name: String)

    /** 读取容器内的文件；文件不存在时为 null。 */
    fun readFile(id: String, path: String): ByteArray?

    /** 写入容器内的文件，已有的会被覆盖。 */
    fun writeFiles(id: String, files: List<ContainerFile>)

    fun logs(id: String, tail: Int): String

    fun exec(id: String, command: List<String>, user: String? = null, timeout: Duration = Duration.ofSeconds(15)): ExecResult

    /**
     * 创建一个不联网、不自动重启的临时容器，用来检查镜像或读写数据卷；不启动，用完由调用方 [remove]。
     * 数据卷不存在时由引擎创建。
     */
    fun createHelper(image: String, command: List<String>, mounts: List<MountSpec> = emptyList(), labels: Map<String, String> = emptyMap()): String

    /** 启动临时容器并等它结束，返回退出码。 */
    fun runHelper(id: String, timeout: Duration): Int

    /** 把容器内的目录打包成 tar 流，包括挂载在其中的数据卷；容器不需要在运行。由调用方关闭。 */
    fun openArchive(id: String, path: String): InputStream

    /** 把 tar 流（可以是 gzip 压缩过的）解压到容器内的 [directory]，保留属主和权限；容器不需要在运行。 */
    fun extractArchive(id: String, directory: String, tar: InputStream)

    /** 镜像内（含宿主机内核提供的 /sys）是否存在某个目录。 */
    fun directoryExists(image: String, path: String): Boolean {
        val id = createHelper(image, listOf("test", "-d", path))
        try {
            return runHelper(id, Duration.ofSeconds(30)) == 0
        } finally {
            remove(id)
        }
    }

    /** 订阅容器状态变化；连接中断时调用 [onClosed]。 */
    fun watchEvents(onEvent: () -> Unit, onClosed: () -> Unit): Closeable

    /** 订阅资源采样，约每秒一次；连接中断时调用 [onClosed]。 */
    fun watchStats(id: String, onSample: (StatsSample) -> Unit, onClosed: () -> Unit): Closeable
}

private val VOLUME_NAME = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{1,127}")

/** 数据卷名不含斜杠和盘符，其余一律视为宿主机路径。 */
fun isVolumeName(source: String): Boolean = VOLUME_NAME.matches(source)
