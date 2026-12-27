package com.scaffold.modules.desktop.domain

import com.fasterxml.jackson.annotation.JsonValue
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import java.time.Instant

/** 桌面的整体状态，由各个容器的状态、正在执行的操作共同得出。 */
enum class DesktopStatus(@get:JsonValue val code: String, val text: String) {
    NOT_CREATED("not_created", "未创建"),
    STARTING("starting", "启动中"),
    RUNNING("running", "运行中"),
    STOPPING("stopping", "停止中"),
    STOPPED("stopped", "已停止"),
    ERROR("error", "异常"),
    REMOVING("removing", "删除中"),
    BACKING_UP("backing_up", "备份中"),
    RESTORING("restoring", "恢复中"),
    UNKNOWN("unknown", "未知");

    companion object {
        fun of(code: String?): DesktopStatus? = entries.firstOrNull { it.code == code }
    }
}

/** 正在执行的操作类型；[status] 为执行期间显示的状态。 */
enum class OperationKind(val status: DesktopStatus, val text: String) {
    START(DesktopStatus.STARTING, "启动"),
    RESTART(DesktopStatus.STARTING, "重启"),
    STOP(DesktopStatus.STOPPING, "停止"),
    REMOVE(DesktopStatus.REMOVING, "删除"),
    BACKUP(DesktopStatus.BACKING_UP, "备份"),
    RESTORE(DesktopStatus.RESTORING, "恢复"),
}

/**
 * 一台桌面的容器；尚未创建的为 null。
 *
 * @property proxy 只有通过订阅上网的桌面才有
 * @property proxyMissing 现在的网关要用订阅代理，但它被删除了
 * @property network 连接虚拟网络；没有它桌面照常使用，所以不算在 [all] 里
 */
data class DesktopContainers(
    val gateway: ContainerSnapshot?,
    val desktop: ContainerSnapshot?,
    val proxy: ContainerSnapshot? = null,
    val proxyMissing: Boolean = false,
    val network: ContainerSnapshot? = null,
) {
    /** 按停止和删除的先后排列。 */
    val all: List<ContainerSnapshot> get() = listOfNotNull(desktop, gateway, proxy)
    val complete: Boolean get() = gateway != null && desktop != null
}

/** [resolveStatus] 的结果；[reason] 说明为什么处于异常或等待状态。 */
data class ResolvedStatus(val status: DesktopStatus, val reason: String? = null)

/** 桌面加入网关的网络后，网关单独重启会让桌面仍连着已经失效的旧网络。 */
fun networkDetached(gateway: ContainerSnapshot, desktop: ContainerSnapshot): Boolean =
    gateway.running && desktop.running && gateway.startedAt != null && desktop.startedAt != null &&
        gateway.startedAt.isAfter(desktop.startedAt)

/** 不考虑正在执行的操作，仅由容器状态得出桌面状态。 */
fun resolveStatus(containers: DesktopContainers): ResolvedStatus {
    val gateway = containers.gateway
    val desktop = containers.desktop
    val proxy = containers.proxy
    if (gateway == null && desktop == null) return ResolvedStatus(DesktopStatus.NOT_CREATED)
    if (gateway == null) return ResolvedStatus(DesktopStatus.ERROR, "网关容器不存在，请重新启动桌面")
    if (desktop == null) return ResolvedStatus(DesktopStatus.ERROR, "桌面容器不存在，请重新启动桌面")
    if (!gateway.running && !desktop.running) {
        val failed = desktop.error ?: gateway.error
        return if (failed != null) ResolvedStatus(DesktopStatus.ERROR, failed) else ResolvedStatus(DesktopStatus.STOPPED)
    }
    return when {
        !gateway.running -> ResolvedStatus(DesktopStatus.ERROR, "网关已停止，桌面无法联网，请重启桌面")
        !desktop.running -> ResolvedStatus(DesktopStatus.ERROR, desktop.error ?: "桌面容器已退出（退出码 ${desktop.exitCode ?: "未知"}）")
        networkDetached(gateway, desktop) -> ResolvedStatus(DesktopStatus.ERROR, "网关单独重启过，桌面已断网，约一分钟内会自动重启桌面")
        containers.proxyMissing -> ResolvedStatus(DesktopStatus.ERROR, "订阅代理容器不存在，桌面无法联网，请重启桌面")
        proxy != null && !proxy.running -> ResolvedStatus(DesktopStatus.ERROR, "订阅代理已停止，桌面无法联网，请重启桌面")
        proxy?.health == "unhealthy" -> ResolvedStatus(DesktopStatus.ERROR, "订阅代理没有响应，请重启桌面")
        gateway.health == "unhealthy" -> ResolvedStatus(DesktopStatus.ERROR, "网关未就绪，请检查上游代理配置")
        desktop.health == "unhealthy" -> ResolvedStatus(DesktopStatus.ERROR, "桌面会话没有响应，可查看日志或重启桌面")
        gateway.healthy && desktop.healthy -> ResolvedStatus(DesktopStatus.RUNNING)
        else -> ResolvedStatus(DesktopStatus.STARTING, if (gateway.healthy) "等待桌面就绪" else "等待网关就绪")
    }
}

/**
 * 打开桌面网页的地址，由前端按自己所在的设备选择。
 *
 * @property path 网页路径，以斜杠开头和结尾
 * @property localPort 在 Docker 所在的电脑上用 HTTP 打开的端口，只监听 127.0.0.1
 * @property lanPort 从其他设备用 HTTPS 打开的端口；为空表示只能在本机打开
 */
data class DesktopEndpoint(val path: String, val localPort: Int, val lanPort: Int?)

/** 桌面连接虚拟网络的情况。 */
enum class NetworkState(@get:JsonValue val code: String) {
    /** 桌面没有运行，或者正在准备 */
    OFF("off"),
    CONNECTING("connecting"),
    CONNECTED("connected"),

    /** 一直连不上，或者网络已被删除 */
    FAILED("failed"),
}

/**
 * 桌面在虚拟网络里的地址。已经加入同一个网络的设备，在任何地方都能用它打开桌面。
 *
 * @property id 网络 ID，设备用它加入
 * @property port 桌面网页的 HTTPS 端口
 */
data class DesktopNetworkView(val id: String, val ip: String, val port: Int, val path: String, val state: NetworkState)

fun networkState(container: ContainerSnapshot?): NetworkState = when {
    // 启动后马上退出，正在被 Docker 反复拉起
    container?.state == "restarting" -> NetworkState.FAILED
    container == null || !container.running -> NetworkState.OFF
    container.healthy -> NetworkState.CONNECTED
    container.health == "unhealthy" -> NetworkState.FAILED
    else -> NetworkState.CONNECTING
}

/** 单个容器的摘要，用于详情展示。 */
data class ContainerView(val name: String, val state: String, val health: String?, val image: String, val startedAt: Instant?)

/** 资源占用；速率单位为字节每秒。 */
data class UsageView(
    /** 占可用 CPU（设置了上限时为上限）的百分比，0–100 */
    val cpuPercent: Double,
    val cpuCores: Double,
    val memoryBytes: Long,
    val memoryLimitBytes: Long,
    val rxRate: Double,
    val txRate: Double,
    val at: Instant,
)

/**
 * 推送给前端的桌面实时状态。
 *
 * @property step 正在执行的步骤，或处于等待、异常状态的原因
 * @property error 最近一次操作失败的原因
 * @property warning 不影响使用但需要留意的问题，如上游代理连不上
 * @property pendingRestart 配置已修改，重启后才生效
 * @property imageOutdated 镜像已重新构建，重启后才使用新镜像
 * @property endpoint 访问地址；连不上 Docker 时为空
 * @property network 在虚拟网络里的地址；没有加入时为空
 * @property proxy 订阅代理的容器；用其他方式上网的桌面为空
 */
data class RuntimeView(
    val id: Long,
    val status: DesktopStatus,
    val step: String? = null,
    val error: String? = null,
    val warning: String? = null,
    val startedAt: Instant? = null,
    val pendingRestart: Boolean = false,
    val imageOutdated: Boolean = false,
    val endpoint: DesktopEndpoint? = null,
    val network: DesktopNetworkView? = null,
    val gateway: ContainerView? = null,
    val desktop: ContainerView? = null,
    val proxy: ContainerView? = null,
    val usage: UsageView? = null,
)

/** 容器引擎状态；不可用时 [message] 说明原因。 */
data class EngineView(
    val available: Boolean,
    val message: String? = null,
    val version: String? = null,
    val cpus: Int? = null,
    val memoryBytes: Long? = null,
)

/** 一次推送的完整内容；[instances] 只包含当前账号可见的桌面。 */
data class RuntimeSnapshot(val engine: EngineView, val instances: List<RuntimeView>, val at: Instant)

/**
 * 网络检测结果。
 *
 * @property online 桌面能否访问公网
 * @property latencyMs 访问耗时（毫秒）
 * @property detail 失败时网关记录的最后一条错误
 */
data class NetworkCheck(val online: Boolean, val latencyMs: Long?, val detail: String?)
