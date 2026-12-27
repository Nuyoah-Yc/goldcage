package com.scaffold.modules.desktop.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.param.ParamReader
import com.scaffold.modules.desktop.domain.ContainerView
import com.scaffold.modules.desktop.domain.DesktopContainers
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopNetworkView
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.EngineView
import com.scaffold.modules.desktop.domain.OperationKind
import com.scaffold.modules.desktop.domain.RuntimeSnapshot
import com.scaffold.modules.desktop.domain.RuntimeView
import com.scaffold.modules.desktop.domain.UsageView
import com.scaffold.modules.desktop.domain.networkState
import com.scaffold.modules.desktop.domain.resolveStatus
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.LocalImage
import com.scaffold.modules.desktop.engine.StatsSample
import com.scaffold.modules.desktop.mapper.DesktopMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.Closeable
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 桌面镜像都带有这个标签，见 `desktop/Dockerfile`。 */
private const val IMAGE_LABEL = "org.opencontainers.image.title"
private const val IMAGE_TITLE = "GoldCage"

const val PARAM_DESKTOP_IMAGE = "desktop.image.default"
const val DEFAULT_DESKTOP_IMAGE = "goldcage-desktop:3"
const val PARAM_GATEWAY_IMAGE = "desktop.image.gateway"
const val DEFAULT_GATEWAY_IMAGE = "ghcr.io/sagernet/sing-box@sha256:bdb4ba8d3e1c1bd045600a68e9c87b2fb1e542b97685f7dfe477dabf3934cd01"
const val PARAM_PROXY_IMAGE = "desktop.image.proxy"
const val DEFAULT_PROXY_IMAGE = "metacubex/mihomo@sha256:7f176a7a6d3f7b6a96aef3c3c811962c58e95e2508f30f6d5fc4a1d9f5936c40"

/** 正在执行的操作；步骤文字随执行推进。 */
class DesktopOperation(val kind: OperationKind) {
    @Volatile
    var step: String = "准备${kind.text}"

    @Volatile
    var cancelled: Boolean = false
}

/**
 * 桌面实时状态。状态以 Docker 为准，每次都重新读取容器，不依赖数据库中的记录：
 * 在别处启动、停止或删除容器，这里也会同步变化。
 *
 * 有人查看时才采样：容器事件触发立即刷新，另外每 [TICK] 刷新一次；没有人查看时不占用任何连接。
 */
@Component
class DesktopMonitor(
    private val engine: ContainerEngine,
    private val mapper: DesktopMapper,
    private val specs: DesktopSpecs,
    private val entry: DesktopEntry,
    private val params: ParamReader,
) : DisposableBean {

    private val threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("desktop-monitor-", 0).factory())
    private val operations = ConcurrentHashMap<Long, DesktopOperation>()
    private val warnings = ConcurrentHashMap<Long, String>()
    private val meters = ConcurrentHashMap<String, Meter>()
    private val viewers = AtomicInteger()

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var version = 0L
    private var dirty = false

    /** 正在刷新：变化标记已经清掉，但 [current] 还是旧的。 */
    private var refreshing = false
    private var loopRunning = false

    private val refreshLock = ReentrantLock()

    @Volatile
    private var current = RuntimeSnapshot(EngineView(false, "正在连接 Docker"), emptyList(), Instant.EPOCH)

    @Volatile
    private var closed = false

    // ── 操作状态，由 DesktopOperator 维护 ──

    fun operationOf(id: Long): DesktopOperation? = operations[id]

    fun beginOperation(id: Long, operation: DesktopOperation): DesktopOperation? = operations.putIfAbsent(id, operation).also { if (it == null) touch() }

    fun endOperation(id: Long, operation: DesktopOperation) {
        operations.remove(id, operation)
        touch()
    }

    fun step(operation: DesktopOperation, text: String) {
        if (operation.step == text) return
        operation.step = text
        touch()
    }

    fun warn(id: Long, text: String?) {
        if (text == null) warnings.remove(id) else warnings[id] = text
    }

    /** 有变化需要尽快推送。 */
    fun touch() = lock.withLock {
        dirty = true
        changed.signalAll()
    }

    // ── 读取 ──

    /** 最近一次状态；超过 [maxAge] 时先刷新。同时到达的请求共用一次刷新。 */
    fun snapshot(maxAge: Duration = Duration.ofSeconds(1)): RuntimeSnapshot {
        val stale = { current.at.isBefore(Instant.now().minus(maxAge)) || lock.withLock { dirty || refreshing } }
        if (stale()) refreshLock.withLock { if (stale()) refresh() }
        return current
    }

    fun containersOf(instance: DesktopInstance): DesktopContainers {
        return containersOf(instance, engine.list(mapOf(LABEL_KEY to instance.instanceKey)))
    }

    /** 一次取得多台桌面的容器，键为桌面主键；比逐台查询少很多次请求。 */
    fun containersOf(instances: List<DesktopInstance>): Map<Long, DesktopContainers> {
        if (instances.isEmpty()) return emptyMap()
        val managed = engine.list(mapOf(LABEL_KEY to null)).groupBy { it.labels[LABEL_KEY] }
        return instances.associate { it.id to containersOf(it, managed[it.instanceKey].orEmpty()) }
    }

    /** [managed] 为本系统给这台桌面创建的容器；没有时，接入的桌面使用原来的 Compose 容器。 */
    private fun containersOf(instance: DesktopInstance, managed: List<ContainerSnapshot>): DesktopContainers {
        if (managed.isNotEmpty()) {
            val gateway = managed.firstOrNull { it.labels[LABEL_ROLE] == ROLE_GATEWAY }
            val proxy = managed.firstOrNull { it.labels[LABEL_ROLE] == ROLE_PROXY }
            return DesktopContainers(
                gateway = gateway,
                desktop = managed.firstOrNull { it.labels[LABEL_ROLE] == ROLE_DESKTOP },
                network = managed.firstOrNull { it.labels[LABEL_ROLE] == ROLE_NETWORK },
                proxy = proxy,
                proxyMissing = proxy == null && gateway?.labels?.containsKey(LABEL_SUBSCRIBED) == true,
            )
        }
        val project = instance.composeProject ?: return DesktopContainers(null, null)
        return composeContainers(engine.list(mapOf(COMPOSE_PROJECT to project)))
    }

    /** 全部桌面共用的镜像。 */
    fun desktopImage(): String = params.text(PARAM_DESKTOP_IMAGE)?.trim() ?: DEFAULT_DESKTOP_IMAGE

    /** 只允许本项目构建的镜像：其他镜像没有登录保护和隔离设置。 */
    fun isDesktopImage(image: LocalImage?): Boolean = image?.labels?.get(IMAGE_LABEL) == IMAGE_TITLE

    /** 启动 [instance] 要用的镜像。停止或移除旧容器前必须先调用，否则桌面关掉后起不来。 */
    fun requireDesktopImage(instance: DesktopInstance): LocalImage {
        val name = desktopImage()
        val image = engine.image(name) ?: throw EngineException("本机没有桌面镜像 $name，请先在项目目录执行 docker build -t $name desktop")
        if (!isDesktopImage(image)) throw EngineException("$name 不是本项目构建的桌面镜像，请检查参数 $PARAM_DESKTOP_IMAGE")
        if (instance.hardwareKey != null && image.labels[HARDWARE_IMAGE_LABEL] != "1") {
            throw EngineException("当前镜像不支持硬件配置，请先在项目目录执行 docker build -t $name desktop")
        }
        return image
    }

    private class SeenImage(val name: String, val id: String?, val at: Instant)

    @Volatile
    private var seenImage: SeenImage? = null

    /** 状态刷新时用的桌面镜像 ID。查镜像比查容器还慢，而它只在重新构建后才变，隔 [IMAGE_TTL] 才查一次。 */
    private fun desktopImageId(name: String): String? {
        val now = Instant.now()
        seenImage?.takeIf { it.name == name && it.at.isAfter(now.minus(IMAGE_TTL)) }?.let { return it.id }
        return engine.imageId(name).also { seenImage = SeenImage(name, it, now) }
    }

    fun gatewayImage(): String = params.text(PARAM_GATEWAY_IMAGE)?.trim() ?: DEFAULT_GATEWAY_IMAGE

    /** 通过订阅上网的桌面用它连接节点。 */
    fun proxyImage(): String = params.text(PARAM_PROXY_IMAGE)?.trim() ?: DEFAULT_PROXY_IMAGE

    fun fingerprint(instance: DesktopInstance): String = specs.fingerprint(instance, desktopImage(), gatewayImage(), proxyImage())

    /** 容器用的就是数据库里的配置，没有等待重启的修改。硬件配置损坏时无从判断，视为不是，不能影响其他桌面。 */
    fun applied(instance: DesktopInstance): Boolean = try {
        instance.appliedHash == fingerprint(instance)
    } catch (_: BusinessException) {
        false
    }

    private fun refresh() = refreshLock.withLock {
        lock.withLock {
            dirty = false
            refreshing = true
        }
        val at = Instant.now()
        current = try {
            val info = engine.info()
            val desktopImage = desktopImage()
            val gatewayImage = gatewayImage()
            val proxyImage = proxyImage()
            val desktopImageId = desktopImageId(desktopImage)
            val reachable = entry.networks()
            val live = HashSet<String>()
            val instances = mapper.selectAll()
            val found = containersOf(instances)
            val views = instances.map { instance ->
                val containers = found.getValue(instance.id)
                // 订阅代理的占用很小，流量也都经过网关，不另外采样
                listOfNotNull(containers.desktop, containers.gateway).filter { it.running }.mapTo(live) { it.id }
                try {
                    viewOf(instance, containers, specs.fingerprint(instance, desktopImage, gatewayImage, proxyImage), desktopImageId, reachable, info.cpus)
                } catch (ex: BusinessException) {
                    // 一个被删除或损坏的参数不能中断其他桌面的状态推送。
                    viewOf(instance, containers, null, desktopImageId, reachable, info.cpus).copy(error = ex.message)
                }
            }
            syncMeters(live)
            RuntimeSnapshot(EngineView(true, null, info.version, info.cpus, info.memoryBytes), views, at)
        } catch (ex: EngineException) {
            log.debug("容器引擎不可用", ex)
            val views = mapper.selectAll().map { instance ->
                val operation = operations[instance.id]
                RuntimeView(instance.id, operation?.kind?.status ?: DesktopStatus.UNKNOWN, operation?.step, instance.lastError.takeIf { operation == null })
            }
            RuntimeSnapshot(EngineView(false, ex.message), views, at)
        }
        lock.withLock {
            refreshing = false
            version++
            changed.signalAll()
        }
    }

    private fun viewOf(
        instance: DesktopInstance,
        containers: DesktopContainers,
        fingerprint: String?,
        desktopImageId: String?,
        reachable: Set<String>,
        cpus: Int,
    ): RuntimeView {
        val operation = operations[instance.id]
        val resolved = resolveStatus(containers)
        val desktop = containers.desktop
        val created = containers.complete
        val gateway = containers.gateway
        val endpoint = entry.endpoint(instance, gateway)
        val unreachable = gateway != null && DesktopEntry.serves(gateway) && specs.networkName(instance) !in reachable
        return RuntimeView(
            id = instance.id,
            status = operation?.kind?.status ?: resolved.status,
            step = operation?.step ?: resolved.reason,
            error = instance.lastError.takeIf { operation == null },
            warning = (if (unreachable) ENTRY_WARNING else warnings[instance.id]).takeIf { resolved.status == DesktopStatus.RUNNING },
            startedAt = desktop?.takeIf { it.running }?.startedAt,
            pendingRestart = created && fingerprint != null && instance.appliedHash != fingerprint,
            imageOutdated = created && desktopImageId != null && desktopImageId != desktop?.imageId,
            endpoint = endpoint,
            network = instance.networkId?.let { DesktopNetworkView(it, instance.networkIp.orEmpty(), DESKTOP_HTTPS, endpoint.path, networkState(containers.network)) },
            gateway = gateway?.let(::containerView),
            desktop = desktop?.let(::containerView),
            proxy = containers.proxy?.let(::containerView),
            usage = usageOf(instance, containers, cpus),
        )
    }

    private fun containerView(item: ContainerSnapshot) =
        ContainerView(item.name, item.state, item.health, item.image, item.startedAt?.takeIf { it.epochSecond > 0 })

    /** CPU 和内存取自桌面容器；两者共用网络，流量只计在网关容器上。 */
    private fun usageOf(instance: DesktopInstance, containers: DesktopContainers, cpus: Int): UsageView? {
        val desktop = containers.desktop?.let { meters[it.id] }?.latest ?: return null
        val gateway = containers.gateway?.let { meters[it.id] }
        val capacity = instance.cpuLimit?.toDouble() ?: cpus.toDouble()
        return UsageView(
            cpuPercent = if (capacity > 0) (desktop.cpuCores / capacity * 100).coerceIn(0.0, 100.0) else 0.0,
            cpuCores = desktop.cpuCores,
            memoryBytes = desktop.memoryBytes,
            memoryLimitBytes = desktop.memoryLimitBytes,
            rxRate = gateway?.rxRate ?: 0.0,
            txRate = gateway?.txRate ?: 0.0,
            at = desktop.at,
        )
    }

    // ── 资源采样 ──

    private class Meter {
        @Volatile
        var latest: StatsSample? = null

        @Volatile
        var rxRate = 0.0

        @Volatile
        var txRate = 0.0

        @Volatile
        var subscription: Closeable? = null

        fun accept(sample: StatsSample) {
            latest?.let { previous ->
                val seconds = Duration.between(previous.at, sample.at).toNanos() / 1e9
                if (seconds > 0) {
                    rxRate = ((sample.rxBytes - previous.rxBytes) / seconds).coerceAtLeast(0.0)
                    txRate = ((sample.txBytes - previous.txBytes) / seconds).coerceAtLeast(0.0)
                }
            }
            latest = sample
        }
    }

    private fun syncMeters(live: Set<String>) {
        val wanted = if (viewers.get() > 0) live else emptySet()
        for (id in meters.keys - wanted) meters.remove(id)?.subscription?.close()
        for (id in wanted - meters.keys) {
            val meter = Meter()
            meters[id] = meter
            try {
                meter.subscription = engine.watchStats(id, meter::accept) { meters.remove(id, meter) }
            } catch (ex: EngineException) {
                meters.remove(id, meter)
                log.debug("无法采样容器 {}", id, ex)
            }
        }
    }

    // ── 推送 ──

    /** 推送 [scope] 范围内的桌面。 */
    fun stream(scope: DataScopeCriteria): SseEmitter = stream { visible(it, scope) }

    /**
     * 打开一条推送连接。每次推送都用 [view] 重新换成当前账号可以看到的内容；
     * 连接到 [STREAM_LIFETIME] 自动结束，由前端重连并重新校验登录与权限。
     */
    fun stream(view: (RuntimeSnapshot) -> Any): SseEmitter {
        if (viewers.get() >= MAX_VIEWERS) throw BusinessException("同时查看的人数过多，请稍后再试")
        // 第一次推送就要有内容，先保证状态是新的
        snapshot()
        val emitter = SseEmitter(STREAM_LIFETIME.toMillis())
        val open = AtomicBoolean(true)
        val finish = { open.set(false); lock.withLock { changed.signalAll() } }
        emitter.onCompletion(finish)
        emitter.onTimeout { finish(); emitter.complete() }
        emitter.onError { finish() }
        viewers.incrementAndGet()
        ensureLoop()
        threads.execute {
            try {
                push(emitter, view, open)
            } catch (ex: Exception) {
                // 浏览器离开页面时写入失败属于正常结束
                log.debug("实时状态推送结束：{}", ex.message)
            } finally {
                viewers.decrementAndGet()
                runCatching { emitter.complete() }
            }
        }
        return emitter
    }

    private fun push(emitter: SseEmitter, view: (RuntimeSnapshot) -> Any, open: AtomicBoolean) {
        var sent = -1L
        while (open.get() && !closed) {
            val latest = awaitVersion(sent)
            if (!open.get()) return
            if (latest == sent) {
                emitter.send(SseEmitter.event().comment("ping"))
                continue
            }
            sent = latest
            emitter.send(SseEmitter.event().name("snapshot").data(view(current)))
        }
    }

    fun visible(snapshot: RuntimeSnapshot, scope: DataScopeCriteria): RuntimeSnapshot {
        if (scope.isAllScope) return snapshot
        val ids = mapper.selectVisibleIds(scope).toSet()
        return snapshot.copy(instances = snapshot.instances.filter { it.id in ids })
    }

    /** 等到出现比 [seen] 更新的状态；[HEARTBEAT] 内没有变化时原样返回。 */
    private fun awaitVersion(seen: Long): Long = lock.withLock {
        var remaining = HEARTBEAT.toNanos()
        while (version == seen && remaining > 0 && !closed) remaining = changed.awaitNanos(remaining)
        version
    }

    /** 有人查看期间保持一个刷新循环，最后一人离开后结束并关闭全部采样。 */
    private fun ensureLoop() = lock.withLock {
        dirty = true
        changed.signalAll()
        if (loopRunning) return@withLock
        loopRunning = true
        threads.execute(::loop)
    }

    private fun loop() {
        var events: Closeable? = null
        val eventsLost = AtomicBoolean(true)
        while (true) {
            try {
                refresh()
                if (current.engine.available && eventsLost.get()) {
                    // 先关旧的再清标记：关闭会触发中断回调，顺序反了会每轮都重新订阅
                    events?.close()
                    events = null
                    eventsLost.set(false)
                    try {
                        events = engine.watchEvents(::touch) { eventsLost.set(true) }
                    } catch (ex: EngineException) {
                        eventsLost.set(true)
                        throw ex
                    }
                }
            } catch (ex: Exception) {
                log.warn("刷新远程桌面状态失败：{}", ex.message)
            }
            val stop = lock.withLock {
                var remaining = TICK.toNanos()
                while (!dirty && remaining > 0 && viewers.get() > 0 && !closed) remaining = changed.awaitNanos(remaining)
                (viewers.get() == 0 || closed).also { if (it) loopRunning = false }
            }
            if (stop) break
            // 一次操作会连续产生多个事件，稍等一下合并成一次刷新
            Thread.sleep(COALESCE)
        }
        events?.close()
        if (viewers.get() == 0) refreshLock.withLock { syncMeters(emptySet()) }
    }

    override fun destroy() {
        closed = true
        lock.withLock { changed.signalAll() }
        meters.values.forEach { it.subscription?.close() }
        threads.shutdownNow()
    }

    companion object {
        const val COMPOSE_PROJECT = "com.docker.compose.project"
        const val COMPOSE_SERVICE = "com.docker.compose.service"
        private const val COMPOSE_ONEOFF = "com.docker.compose.oneoff"

        private val log = LoggerFactory.getLogger(DesktopMonitor::class.java)
        private val TICK: Duration = Duration.ofSeconds(2)
        private val COALESCE: Duration = Duration.ofMillis(120)
        private val IMAGE_TTL: Duration = Duration.ofSeconds(10)
        private val HEARTBEAT: Duration = Duration.ofSeconds(15)
        private val STREAM_LIFETIME: Duration = Duration.ofMinutes(10)
        private const val MAX_VIEWERS = 200
        internal const val ENTRY_WARNING = "桌面网页入口没有接通，暂时打不开。一般一分钟内自动恢复，否则请检查管理后台的 entry 服务"

        /**
         * Compose 项目中的网关与桌面。
         * 用 Compose 构建的桌面镜像自带项目名和服务名标签，任何用它创建的容器都会继承，所以不能只看这两个标签：
         * 排除本系统创建的容器，并要求有 Compose 创建容器时才写入的 oneoff=False；桌面优先取共用该网关网络的那个。
         */
        fun composeContainers(items: List<ContainerSnapshot>): DesktopContainers {
            val services = items.filter { LABEL_KEY !in it.labels && it.labels[COMPOSE_ONEOFF].equals("false", ignoreCase = true) }
            val gateway = services.firstOrNull { it.labels[COMPOSE_SERVICE] == "net" }
            val desktops = services.filter { it.labels[COMPOSE_SERVICE] == "desktop" }
            val attached = gateway?.let { setOf("container:${it.id}", "container:${it.name}") }.orEmpty()
            return DesktopContainers(gateway, desktops.firstOrNull { it.networkMode in attached } ?: desktops.firstOrNull())
        }
    }
}
