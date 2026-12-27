package com.scaffold.modules.desktop.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.modules.desktop.domain.BackupManifest
import com.scaffold.modules.desktop.domain.DesktopContainers
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.NetworkCheck
import com.scaffold.modules.desktop.domain.OperationKind
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.domain.RemoveScope
import com.scaffold.modules.desktop.domain.networkDetached
import com.scaffold.modules.desktop.domain.resolveStatus
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.mapper.DesktopMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 桌面的启动、停止、重启和删除。启动可能要几分钟，所以都在后台执行：接口立即返回，进度通过 [DesktopMonitor] 推送。
 * 同一台桌面同一时间只执行一个操作；停止和删除可以打断正在进行的启动和备份。
 */
@Component
class DesktopOperator(
    private val engine: ContainerEngine,
    private val mapper: DesktopMapper,
    private val specs: DesktopSpecs,
    private val monitor: DesktopMonitor,
    private val entry: DesktopEntry,
    private val network: DesktopNetwork,
    private val backups: DesktopBackups,
    private val subscriptions: DesktopSubscriptions,
    @Value("\${scaffold.desktop.poll-interval:1s}") private val pollInterval: Duration,
    @Value("\${scaffold.desktop.recover-delay:20s}") private val recoverDelay: Duration,
    @Value("\${scaffold.desktop.recover-interval:30s}") private val recoverInterval: Duration,
    @Value("\${scaffold.desktop.gateway-timeout:1m}") private val gatewayTimeout: Duration,
    @Value("\${scaffold.desktop.subscription-timeout:20s}") private val subscriptionTimeout: Duration,
) : DisposableBean {

    private val threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("desktop-operator-", 0).factory())
    private val locks = ConcurrentHashMap<Long, ReentrantLock>()
    private val nodeLocks = ConcurrentHashMap<Long, ReentrantLock>()

    /** 选定的节点用不了而断网的桌面。只在自动恢复的线程里使用。 */
    private val blocked = HashSet<Long>()

    /** 操作被后来的停止或删除打断。 */
    private class CancelledException : RuntimeException()

    fun start(instance: DesktopInstance) = submit(instance, OperationKind.START) { bringUp(it, instance.id, restart = false) }

    fun restart(instance: DesktopInstance) = submit(instance, OperationKind.RESTART) { bringUp(it, instance.id, restart = true) }

    fun stop(instance: DesktopInstance) = submit(instance, OperationKind.STOP) { operation ->
        mapper.updateDesired(instance.id, false)
        val containers = monitor.containersOf(instance)
        monitor.step(operation, "正在停止桌面")
        containers.desktop?.let { engine.stop(it.id, STOP_TIMEOUT) }
        monitor.step(operation, "正在停止网关")
        containers.gateway?.let { engine.stop(it.id, STOP_TIMEOUT) }
        containers.proxy?.let { engine.stop(it.id, STOP_TIMEOUT) }
        // 放在最后：它停不下来时照样报错，但桌面已经停好了
        containers.network?.let { engine.stop(it.id, NETWORK_STOP_TIMEOUT) }
    }

    fun remove(instance: DesktopInstance, scope: RemoveScope, operatorName: String) = submit(instance, OperationKind.REMOVE) { operation ->
        if (scope != RemoveScope.RECORD) {
            monitor.step(operation, "正在删除容器")
            removeContainers(instance, monitor.containersOf(instance))
        }
        if (scope == RemoveScope.DATA) {
            // 旧目录可能和其他桌面共用同一个数据卷，还有桌面在用的必须留下
            val shared = mapper.selectAll().filter { it.id != instance.id }.flatMap { it.volumes().values }.toSet()
            for (volume in instance.volumes().values.filter { it !in shared }.distinct()) {
                monitor.step(operation, "正在删除数据卷 $volume")
                engine.removeVolume(volume)
            }
        }
        network.leave(instance.networkId, instance.networkMember)
        mapper.softDelete(instance.id, operatorName)
        monitor.warn(instance.id, null)
        locks.remove(instance.id)
        nodeLocks.remove(instance.id)
    }

    /** 备份前先关闭桌面，避免浏览器等程序的数据只写了一半；原来在运行的，备份后恢复运行，备份失败也一样。 */
    fun backup(instance: DesktopInstance, remark: String?, operatorName: String) = submit(instance, OperationKind.BACKUP) { operation ->
        val running = shutDown(operation, instance)
        val failure = try {
            backups.save(instance, monitor.desktopImage(), remark, operatorName) { progress(operation, it) }
            null
        } catch (ex: CancelledException) {
            throw ex
        } catch (ex: Exception) {
            ex
        }
        if (running) {
            try {
                bringUp(operation, instance.id, restart = false)
            } catch (ex: EngineException) {
                throw if (failure == null) EngineException("数据已备份，但桌面没有恢复运行：${ex.message}", ex) else failure.apply { addSuppressed(ex) }
            }
        }
        failure?.let { throw it }
    }

    /** 用备份覆盖现有数据。先确认备份完好才关闭桌面；中途失败时数据不完整，保持停止，等用户重新恢复。 */
    fun restore(instance: DesktopInstance, backup: BackupManifest) = submit(instance, OperationKind.RESTORE) { operation ->
        backups.using(backup) {
            backups.verify(backup) { progress(operation, it) }
            val running = shutDown(operation, instance)
            mapper.updateDesired(instance.id, false)
            try {
                backups.load(instance, monitor.desktopImage(), backup) { progress(operation, it) }
            } catch (ex: EngineException) {
                throw EngineException("${ex.message}。桌面的数据可能不完整，请重新恢复后再启动", ex)
            }
            mapper.updateRestored(instance.id, backup.keyringPassword)
            if (running) bringUp(operation, instance.id, restart = false)
        }
    }

    /** 关闭正在运行的桌面，返回原来是否在运行；网关不用停。 */
    private fun shutDown(operation: DesktopOperation, instance: DesktopInstance): Boolean {
        val desktop = monitor.containersOf(instance).desktop?.takeIf { it.running } ?: return false
        // 备份或恢复后还要启动。镜像或引用的参数已无效时，先让用户修复，桌面保持运行。
        monitor.requireDesktopImage(instance)
        DesktopRules.hardwareConfig(instance)
        progress(operation, "正在关闭桌面")
        engine.stop(desktop.id, STOP_TIMEOUT)
        return true
    }

    // ── 调度 ──

    private fun submit(instance: DesktopInstance, kind: OperationKind, block: (DesktopOperation) -> Unit) {
        val operation = DesktopOperation(kind)
        val running = monitor.beginOperation(instance.id, operation)
        if (running != null) {
            val interrupts = kind in INTERRUPTING && running.kind in INTERRUPTIBLE
            if (!interrupts) throw BusinessException("「${instance.instanceName}」正在${running.kind.text}，请稍候")
            // 先占住位置再等被打断的操作退出，期间页面显示新的操作
            running.cancelled = true
            monitor.endOperation(instance.id, running)
            if (monitor.beginOperation(instance.id, operation) != null) throw BusinessException("「${instance.instanceName}」正在处理其他操作，请稍候")
        }
        threads.execute {
            try {
                locks.computeIfAbsent(instance.id) { ReentrantLock() }.withLock { run(instance, kind, operation, block) }
            } finally {
                monitor.endOperation(instance.id, operation)
            }
        }
    }

    private fun run(instance: DesktopInstance, kind: OperationKind, operation: DesktopOperation, block: (DesktopOperation) -> Unit) {
        try {
            mapper.updateError(instance.id, null)
            block(operation)
        } catch (_: CancelledException) {
            log.info("「{}」的{}已被打断", instance.instanceName, kind.text)
        } catch (_: InterruptedException) {
            log.info("「{}」的{}因后端关闭而中断", instance.instanceName, kind.text)
        } catch (ex: Exception) {
            val message = if (ex is EngineException || ex is BusinessException) ex.message else "系统内部错误，请查看后端日志"
            log.warn("「{}」{}失败：{}", instance.instanceName, kind.text, message, ex)
            mapper.updateError(instance.id, "${kind.text}失败：$message".take(MAX_ERROR))
        }
    }

    // ── 启动 ──

    private fun bringUp(operation: DesktopOperation, id: Long, restart: Boolean) {
        // 排队期间配置可能又改过，以最新的为准
        val instance = mapper.selectById(id) ?: return
        mapper.updateDesired(id, true)
        monitor.warn(id, null)

        progress(operation, "正在检查镜像")
        val desktopImage = monitor.desktopImage()
        val localImage = monitor.requireDesktopImage(instance)
        val gatewayImage = monitor.gatewayImage()
        val proxyImage = monitor.proxyImage()
        val hash = specs.fingerprint(instance, desktopImage, gatewayImage, proxyImage)
        if (engine.imageId(gatewayImage) == null) {
            progress(operation, "正在拉取网关镜像")
            engine.pull(gatewayImage) { percent -> progress(operation, "正在拉取网关镜像 $percent%") }
        }
        if (instance.subscribed && engine.imageId(proxyImage) == null) {
            progress(operation, "正在拉取订阅代理镜像")
            engine.pull(proxyImage) { percent -> progress(operation, "正在拉取订阅代理镜像 $percent%") }
        }

        var containers = monitor.containersOf(instance)
        val reusable = containers.complete && instance.subscribed == (containers.proxy != null) && instance.appliedHash == hash && containers.desktop?.imageId == localImage.id
        if (!reusable) {
            if (containers.all.isNotEmpty()) {
                progress(operation, "正在按新配置重建容器")
                removeContainers(instance, containers)
            }
            if (instance.imports().isNotEmpty()) {
                // 会改写数据卷，中途不能打断：先检查一次取消，之后一口气做完
                progress(operation, "正在把原来的目录合并进数据卷")
                backups.merge(instance, desktopImage)
                mapper.clearImports(id)
            }
            create(operation, instance, desktopImage, gatewayImage, proxyImage)
            mapper.updateApplied(id, hash)
            containers = monitor.containersOf(instance)
        }
        val gateway = containers.gateway ?: throw EngineException("网关容器创建后又被删除")
        val desktop = containers.desktop ?: throw EngineException("桌面容器创建后又被删除")
        if (DesktopEntry.serves(gateway)) entry.attach(listOf(instance))

        // 桌面共用网关的网络：网关只要重启过，桌面就必须跟着重启
        val refreshNetwork = restart || !gateway.running || networkDetached(gateway, desktop)
        if (refreshNetwork && desktop.running) {
            progress(operation, "正在停止桌面")
            engine.stop(desktop.id, STOP_TIMEOUT)
        }
        if (restart && gateway.running) engine.stop(gateway.id, STOP_TIMEOUT)
        var nodeReady = true
        try {
            containers.proxy?.let { nodeReady = startProxy(operation, instance, it, restart) }
            progress(operation, "正在启动网关")
            engine.start(gateway.id)
            await(operation, gateway.id, instance, "网关", gatewayTimeout) { "正在等待网关就绪" }
        } catch (ex: EngineException) {
            // 代理或网关没起来时桌面显示为已停止，不能留着代理在后台运行
            containers.proxy?.let { runCatching { engine.stop(it.id, STOP_TIMEOUT) } }
            throw ex
        }

        progress(operation, "正在启动桌面")
        engine.start(desktop.id)
        var nextTry = System.nanoTime()
        await(operation, desktop.id, instance, "桌面", DESKTOP_TIMEOUT) {
            // 桌面首次启动要联网安装程序，不能等启动完再选节点；订阅下载得晚时，一有节点就选上
            if (!nodeReady && System.nanoTime() >= nextTry) {
                nodeReady = containers.proxy?.let { chooseNode(instance, it.id) } ?: true
                nextTry = System.nanoTime() + NODE_RETRY.toNanos()
            }
            "正在等待桌面就绪${initProgress(desktop.id)}"
        }
        verifyLogin(operation, desktop.id)
        connectNetwork(operation, instance)
        progress(operation, "正在检测网络")
        monitor.warn(id, proxyWarning(instance, monitor.containersOf(instance)))
    }

    /** 确认桌面要求登录之后才接入虚拟网络。没有它桌面也能用，所以失败只记录日志，之后由定期检查重试。 */
    private fun connectNetwork(operation: DesktopOperation, instance: DesktopInstance) {
        if (instance.networkId != null) progress(operation, "正在加入虚拟网络")
        try {
            network.sync(instance, monitor.containersOf(instance))
        } catch (ex: EngineException) {
            log.warn("「{}」没有加入虚拟网络：{}", instance.instanceName, ex.message)
        }
    }

    /** 加入、退出或更换虚拟网络后，让正在运行的桌面马上生效，不用重启；正在执行其他操作时排在它后面。 */
    fun refreshVirtualNetwork(id: Long) = threads.execute {
        locks.computeIfAbsent(id) { ReentrantLock() }.withLock {
            try {
                val instance = mapper.selectById(id) ?: return@withLock
                val containers = monitor.containersOf(instance)
                if (network.outdated(instance, containers)) network.sync(instance, containers)
            } catch (ex: Exception) {
                log.warn("桌面 {} 的虚拟网络没有更新，稍后自动重试：{}", id, ex.message)
            }
        }
        monitor.touch()
    }

    /** 返回选定的节点是否已经可以使用；还不能用时先断网，由调用方继续尝试。 */
    private fun startProxy(operation: DesktopOperation, instance: DesktopInstance, proxy: ContainerSnapshot, restart: Boolean): Boolean {
        if (restart && proxy.running) engine.stop(proxy.id, STOP_TIMEOUT)
        progress(operation, "正在启动订阅代理")
        engine.start(proxy.id)
        await(operation, proxy.id, instance, "订阅代理", gatewayTimeout) { "正在等待订阅代理就绪" }
        try {
            // 订阅暂时下载不了也照常启动，桌面里的文件和程序仍然能用；最后的网络检测会说明原因
            subscriptions.awaitNodes(proxy.id, subscriptionTimeout) { progress(operation, "正在下载订阅") }
        } catch (ex: EngineException) {
            log.info("「{}」没能读取订阅：{}", instance.instanceName, ex.message)
        }
        return chooseNode(instance, proxy.id).also { if (!it) log.info("「{}」选定的节点还不能用，恢复之前不能上网", instance.instanceName) }
    }

    /** 选定节点；订阅还没有下载成功，或者节点不在订阅里时返回 false。 */
    private fun chooseNode(instance: DesktopInstance, proxy: String): Boolean = try {
        // 先看有没有节点再选：选的途中才下载好的，地址对照表还没有核对，下次再选一遍
        val loaded = subscriptions.hasNodes(proxy)
        applyNode(instance.id, proxy) && loaded
    } catch (ex: EngineException) {
        log.info("「{}」没能选定节点：{}", instance.instanceName, ex.message)
        false
    }

    /**
     * 让运行中的代理 [proxy] 改用数据库里选定的节点；节点不在订阅里时断网并返回 false。
     * 在锁内读取配置：几处同时切换时，以最后保存的为准。选之前先核对节点的地址对照表，否则选上了也连不通。
     */
    fun applyNode(id: Long, proxy: String): Boolean {
        nodeLocks.computeIfAbsent(id) { ReentrantLock() }.withLock {
            subscriptions.syncHosts(proxy)
            val instance = mapper.selectById(id) ?: return false
            return subscriptions.use(proxy, instance.proxyNode)
        }
    }

    private fun create(operation: DesktopOperation, instance: DesktopInstance, desktopImage: String, gatewayImage: String, proxyImage: String) {
        progress(operation, "正在创建网关")
        engine.ensureNetwork(specs.networkName(instance), specs.labels(instance, ROLE_GATEWAY))
        val created = mutableListOf<String>()
        try {
            if (instance.subscribed) created += engine.create(specs.proxy(instance, proxyImage))
            val gatewayId = engine.create(specs.gateway(instance, gatewayImage)).also(created::add)
            progress(operation, "正在创建桌面")
            engine.create(specs.desktop(instance, desktopImage, gatewayId, engine.directoryExists(desktopImage, DMI_DIRECTORY)))
        } catch (ex: RuntimeException) {
            // 只剩网关的半成品会被显示成异常，创建失败时一并清理
            created.forEach { runCatching { engine.remove(it) } }
            throw ex
        }
    }

    private fun removeContainers(instance: DesktopInstance, containers: DesktopContainers) {
        containers.desktop?.takeIf { it.running }?.let { engine.stop(it.id, STOP_TIMEOUT) }
        (containers.all + listOfNotNull(containers.network)).forEach { engine.remove(it.id) }
        containers.proxy?.let { subscriptions.forget(it.id) }
        entry.detach(instance)
        engine.removeNetwork(specs.networkName(instance))
    }

    /** 等待健康检查通过。首次启动要在线安装工具，可能超过健康检查的宽限期，所以只要容器还在运行就继续等。 */
    private fun await(
        operation: DesktopOperation,
        id: String,
        instance: DesktopInstance,
        label: String,
        timeout: Duration,
        step: () -> String,
    ) {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            val container = monitor.containersOf(instance).all.firstOrNull { it.id == id }
                ?: throw EngineException("${label}容器在启动过程中被删除")
            if (container.healthy) return
            if (container.state != "running" && container.state != "created") {
                val reason = lastLogs(container)
                // 自动重启策略会让它反复崩溃，先停下来
                engine.stop(id, STOP_TIMEOUT)
                throw EngineException("${label}启动后退出。$reason")
            }
            if (System.nanoTime() > deadline) throw EngineException("${label}超过 ${timeout.toMinutes()} 分钟没有就绪。${lastLogs(container)}")
            progress(operation, step())
            Thread.sleep(pollInterval)
        }
    }

    private fun lastLogs(container: ContainerSnapshot): String {
        container.error?.let { return it }
        val lines = runCatching { engine.logs(container.id, 5) }.getOrDefault("").lines().filter { it.isNotBlank() }
        return if (lines.isEmpty()) "没有日志输出" else "最近日志：" + lines.takeLast(2).joinToString(" ") { withoutTimestamp(it) }.take(400)
    }

    /** 桌面镜像的初始化脚本会输出 `[init]`、`[update]` 开头的说明，取最后一条显示给用户。 */
    private fun initProgress(id: String): String {
        val lines = runCatching { engine.logs(id, 30) }.getOrDefault("").lines().map(::withoutTimestamp)
        val last = lines.lastOrNull { it.startsWith("[init]") || it.startsWith("[update]") } ?: return ""
        return "：" + last.substringAfter("] ").take(80)
    }

    /** 核对桌面网页确实要求登录，避免因镜像或配置问题把没有密码的桌面开放出去。 */
    private fun verifyLogin(operation: DesktopOperation, id: String) {
        progress(operation, "正在核对登录保护")
        val deadline = System.nanoTime() + LOGIN_TIMEOUT.toNanos()
        while (true) {
            val code = engine.exec(id, listOf("curl", "-q", "--noproxy", "*", "-s", "-m", "3", "-o", "/dev/null", "-w", "%{http_code}", "http://127.0.0.1:3000/")).text.trim()
            if (code == "401") return
            if (code.startsWith("2")) {
                engine.stop(id, STOP_TIMEOUT)
                throw EngineException("桌面没有要求登录，已自动停止。请检查所用镜像是否为本项目构建")
            }
            if (System.nanoTime() > deadline) throw EngineException("桌面网页服务没有响应（状态 $code），请查看桌面日志")
            progress(operation, "正在核对登录保护")
            Thread.sleep(pollInterval)
        }
    }

    private fun proxyWarning(instance: DesktopInstance, containers: DesktopContainers): String? {
        // 桌面已经可以使用，检测本身出错不算启动失败
        val result = try {
            checkNetwork(containers)
        } catch (ex: EngineException) {
            log.info("「{}」的网络检测没有完成：{}", instance.instanceName, ex.message)
            NetworkCheck(false, null, null)
        }
        if (result.online) return null
        val reason = when {
            instance.proxyType == ProxyType.DIRECT -> ""
            instance.subscribed -> "，" + (subscriptionProblem(instance, containers) ?: "请在桌面详情里换一个节点")
            else -> "，请检查上游代理 ${instance.proxyHost}:${instance.proxyPort}"
        }
        return "桌面暂时无法上网$reason"
    }

    private fun subscriptionProblem(instance: DesktopInstance, containers: DesktopContainers): String? = try {
        containers.proxy?.takeIf { it.running }?.let { subscriptions.read(it.id, instance.proxyNode).problem }
    } catch (ex: EngineException) {
        log.info("没能读取「{}」的订阅状态：{}", instance.instanceName, ex.message)
        null
    }

    /** 重新检测能否上网并更新页面上的提醒；返回提醒内容，能上网时为 null。 */
    fun refreshNetwork(instance: DesktopInstance): String? =
        proxyWarning(instance, monitor.containersOf(instance)).also { monitor.warn(instance.id, it) }

    /** 换了节点或更新了订阅后，在后台重新检测，页面上的提醒不会停留在之前的结果。 */
    fun recheckNetwork(instance: DesktopInstance) {
        threads.execute {
            try {
                refreshNetwork(instance)
                monitor.touch()
            } catch (ex: EngineException) {
                log.info("「{}」的网络检测没有完成：{}", instance.instanceName, ex.message)
            }
        }
    }

    /** 从桌面内访问一个固定的公网地址，检验网关、上游代理和 DNS 整条链路。 */
    fun checkNetwork(containers: DesktopContainers): NetworkCheck {
        val desktop = containers.desktop?.takeIf { it.running } ?: throw EngineException("桌面没有在运行")
        val result = engine.exec(
            desktop.id,
            listOf("curl", "-q", "-s", "-m", "8", "-o", "/dev/null", "-w", "%{http_code} %{time_total}", CHECK_URL),
            timeout = Duration.ofSeconds(15),
        ).text.trim().split(" ")
        if (result.first() == "204") return NetworkCheck(true, result.last().toDoubleOrNull()?.let { (it * 1000).toLong() }, null)
        val gatewayLog = containers.gateway?.let { runCatching { engine.logs(it.id, 20) }.getOrNull() }.orEmpty()
        return NetworkCheck(false, null, gatewayLog.lines().lastOrNull { "ERROR" in it }?.let(::gatewayError))
    }

    private fun progress(operation: DesktopOperation, text: String) {
        if (operation.cancelled || Thread.currentThread().isInterrupted) throw CancelledException()
        monitor.step(operation, text)
    }

    // ── 自动恢复 ──

    /**
     * 后端启动后先做一次开机恢复，之后定期检查断网的桌面。每次都顺便核对统一入口：入口重建后不再连着各台桌面的网络，要重新接入；
     * 也核对虚拟网络，补上之前没有成功的加入和退出。
     *
     * 开机恢复：Docker 重启后会先后拉起各个容器，但桌面依赖网关的网络，先于网关启动时会失败且不再重试。
     * 网关在运行、桌面没起来或断网，而且用户没有要求停止的，自动重启。
     */
    @EventListener(ApplicationReadyEvent::class)
    fun keepRecovering() {
        threads.execute {
            try {
                attachEntry()
                Thread.sleep(recoverDelay)
                recover("没有随 Docker 恢复") { _, containers -> containers.gateway?.running == true && resolveStatus(containers).status == DesktopStatus.ERROR }
                var suspects = emptySet<Long>()
                while (true) {
                    Thread.sleep(recoverInterval)
                    attachEntry()
                    refreshVirtualNetworks()
                    suspects = recoverDetached(suspects)
                    restoreNodes()
                }
            } catch (_: InterruptedException) {
                // 后端正在关闭
            }
        }
    }

    private fun attachEntry() {
        try {
            val idle = mapper.selectAll().filter { monitor.operationOf(it.id) == null }
            val containers = monitor.containersOf(idle)
            entry.attach(idle.filter { containers.getValue(it.id).gateway?.let(DesktopEntry::serves) == true })
        } catch (ex: Exception) {
            log.debug("跳过桌面入口检查：{}", ex.message)
        }
    }

    private fun refreshVirtualNetworks() {
        try {
            val idle = mapper.selectAll().filter { monitor.operationOf(it.id) == null }
            val containers = monitor.containersOf(idle)
            idle.filter { network.outdated(it, containers.getValue(it.id)) }.forEach { refreshVirtualNetwork(it.id) }
        } catch (ex: Exception) {
            log.debug("跳过虚拟网络检查：{}", ex.message)
        }
    }

    /**
     * 网关异常退出后 Docker 会自动拉起它，但桌面仍连着已经失效的旧网络，网页和外网都不通，只能重启桌面。
     * 连续两次检查都断网才处理，避开用户自己正在重启容器的间隙。只处理断网：在别处停掉的桌面视为用户的意思。
     */
    private fun recoverDetached(suspects: Set<Long>): Set<Long> {
        val detached = HashSet<Long>()
        recover("因网关重启而断网") { id, containers ->
            val gateway = containers.gateway
            val desktop = containers.desktop
            gateway != null && desktop != null && networkDetached(gateway, desktop) && detached.add(id) && id in suspects
        }
        return detached
    }

    /**
     * 选定的节点没有生效时重新选定。代理启动时订阅还没有下载成功的，要等 mihomo 自己重试成功后才选得上，在那之前桌面断网。
     * 顺便核对节点的地址对照表：mihomo 会自己定时更新订阅，对照表可能跟着变。
     * 配置还没有重启生效的只核对对照表，不选节点：代理用的可能仍是原来的订阅。
     */
    private fun restoreNodes() {
        try {
            val idle = mapper.selectAll().filter { it.subscribed && it.desiredRunning && monitor.operationOf(it.id) == null }
            val containers = monitor.containersOf(idle)
            for (instance in idle) {
                val proxy = containers.getValue(instance.id).proxy?.takeIf { it.healthy } ?: continue
                try {
                    val remapped = subscriptions.syncHosts(proxy.id)
                    if (!monitor.applied(instance)) {
                        if (remapped) recheckNetwork(instance)
                        continue
                    }
                    val using = subscriptions.uses(proxy.id, instance.proxyNode)
                    val fine = using || applyNode(instance.id, proxy.id)
                    // 刚断网或刚恢复时重新检测一次，卡片上的提醒随之更新
                    val changed = if (fine) blocked.remove(instance.id) || !using else blocked.add(instance.id)
                    if (!changed && !remapped) continue
                    val event = when {
                        !fine -> "选定的节点不在订阅里，已断网"
                        changed -> "已恢复使用选定的节点"
                        else -> "订阅里节点的地址有变化，已更新"
                    }
                    log.info("「{}」{}", instance.instanceName, event)
                    recheckNetwork(instance)
                } catch (ex: EngineException) {
                    log.debug("没能核对「{}」的节点：{}", instance.instanceName, ex.message)
                }
            }
        } catch (ex: Exception) {
            log.debug("跳过订阅节点检查：{}", ex.message)
        }
    }

    private fun recover(reason: String, broken: (Long, DesktopContainers) -> Boolean) {
        try {
            for (instance in mapper.selectAll().filter { it.desiredRunning && monitor.operationOf(it.id) == null }) {
                try {
                    if (!broken(instance.id, monitor.containersOf(instance))) continue
                    log.info("「{}」{}，自动重启桌面", instance.instanceName, reason)
                    restart(instance)
                } catch (ex: BusinessException) {
                    log.info("「{}」正在执行其他操作，跳过自动恢复", instance.instanceName)
                }
            }
        } catch (ex: Exception) {
            log.debug("跳过远程桌面恢复检查：{}", ex.message)
        }
    }

    override fun destroy() {
        threads.shutdownNow()
    }

    companion object {
        private val log = LoggerFactory.getLogger(DesktopOperator::class.java)
        private val INTERRUPTING = setOf(OperationKind.STOP, OperationKind.REMOVE)

        /** 恢复备份不能打断：清空之后停在半路，数据就不完整了。 */
        private val INTERRUPTIBLE = setOf(OperationKind.START, OperationKind.RESTART, OperationKind.BACKUP)
        private val STOP_TIMEOUT: Duration = Duration.ofSeconds(10)
        private val NODE_RETRY: Duration = Duration.ofSeconds(3)
        private val NETWORK_STOP_TIMEOUT: Duration = Duration.ofSeconds(3)
        private val DESKTOP_TIMEOUT: Duration = Duration.ofMinutes(12)
        private val LOGIN_TIMEOUT: Duration = Duration.ofSeconds(45)
        private const val MAX_ERROR = 1000
        private const val CHECK_URL = "https://www.gstatic.com/generate_204"
        private val ANSI = Regex("\u001B\\[[0-9;]*m")

        /** 网关日志形如 `时间 ERROR[序号] [连接号 耗时] 原因`，只保留原因。 */
        internal fun gatewayError(line: String): String = line.replace(ANSI, "").replaceFirst(Regex("^.*?ERROR(\\[\\d+])?\\s*(\\[[^]]*]\\s*)?"), "").take(300)

        /** 日志行以引擎加的时间戳开头。 */
        internal fun withoutTimestamp(line: String): String = line.replaceFirst(Regex("^\\d{4}-\\d\\d-\\d\\dT\\S+ "), "")
    }
}
