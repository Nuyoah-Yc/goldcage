package com.scaffold.modules.alert.service

import com.scaffold.modules.alert.domain.AlertKind
import com.scaffold.modules.alert.domain.AlertSetting
import com.scaffold.modules.alert.domain.Finding
import com.scaffold.modules.alert.domain.Inspection
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.RuntimeView
import com.scaffold.modules.desktop.mapper.DesktopMapper
import com.scaffold.modules.desktop.service.DesktopMonitor
import com.scaffold.modules.desktop.service.DesktopOperator
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** 逐项检查有没有问题。只看不动：发现问题后的记录和通知由 [AlertWatcher] 负责，桌面的自动恢复仍由 [DesktopOperator] 负责。 */
@Component
class AlertInspector(
    private val monitor: DesktopMonitor,
    private val operator: DesktopOperator,
    private val desktops: DesktopMapper,
    private val redis: StringRedisTemplate,
    private val disks: DiskProbe,
) : DisposableBean {

    private class Online(val at: Instant, val problem: String?)

    /** 每台桌面最近一次上网检测的结果。只在巡检线程里使用。 */
    private val online = HashMap<Long, Online>()
    private val checks = Executors.newFixedThreadPool(4, Thread.ofVirtual().name("alert-network-", 0).factory())

    /** [open] 为正在告警的问题标识，磁盘空间据此留出余量，避免在阈值附近来回通知。 */
    fun inspect(now: Instant, setting: AlertSetting, open: Set<String>): Inspection {
        val common = diskFindings(setting, open) + listOfNotNull(cacheFinding())
        // 不用缓存的状态，每次都重新读取
        val snapshot = monitor.snapshot(Duration.ZERO)
        if (!snapshot.engine.available) {
            // 连不上 Docker 时，桌面的情况都无从得知
            val finding = Finding(AlertKind.ENGINE, "Docker", snapshot.engine.message ?: "无法连接 Docker")
            return Inspection(common + finding) { key -> ABOUT_DESKTOPS.any { key.startsWith("${it.code}:") } }
        }

        val instances = desktops.selectAll()
        val views = snapshot.instances.associateBy { it.id }
        val findings = ArrayList(common)
        val unknown = HashSet<String>()
        val running = ArrayList<DesktopInstance>()
        for (instance in instances) {
            val view = views[instance.id]
            if (view == null || view.status in BUSY || monitor.operationOf(instance.id) != null) {
                unknown += Finding.keyOf(AlertKind.DESKTOP, instance.id)
                unknown += Finding.keyOf(AlertKind.OFFLINE, instance.id)
                continue
            }
            desktopFinding(instance, view)?.let(findings::add)
            when (view.status) {
                DesktopStatus.RUNNING -> running += instance
                DesktopStatus.ERROR, DesktopStatus.STARTING -> unknown += Finding.keyOf(AlertKind.OFFLINE, instance.id)
                else -> Unit
            }
        }
        val closed = running.filter { views.getValue(it.id).warning == DesktopMonitor.ENTRY_WARNING }
        if (closed.isNotEmpty()) {
            findings += Finding(AlertKind.ENTRY, "entry 服务", "管理后台的 entry 服务没有接通，${names(closed)}的网页打不开")
        }
        findings += offlineFindings(now, if (setting.checkNetwork) running else emptyList())
        return Inspection(findings, unknown::contains)
    }

    private fun desktopFinding(instance: DesktopInstance, view: RuntimeView): Finding? {
        val (detail, confirm) = when {
            view.error != null -> view.error to null
            view.status == DesktopStatus.ERROR -> (view.step ?: "桌面异常") to null
            // 没有人在操作却一直没有就绪，多半是在反复崩溃重启
            view.status == DesktopStatus.STARTING -> "长时间没有就绪：${view.step ?: "等待桌面就绪"}" to SLOW_START
            else -> return null
        }
        return Finding(AlertKind.DESKTOP, instance.instanceName, detail, instance.id.toString(), instance.id, confirm)
    }

    /** 平时每 [NETWORK_INTERVAL] 检测一次，发现不通后每次巡检都复查，尽快确认是真的断网还是偶发。 */
    private fun offlineFindings(now: Instant, running: List<DesktopInstance>): List<Finding> {
        online.keys.retainAll(running.map { it.id }.toSet())
        val due = running.filter { instance -> online[instance.id]?.let { it.problem != null || !it.at.plus(NETWORK_INTERVAL).isAfter(now) } ?: true }
        val results = checks.invokeAll(due.map { Callable { operator.refreshNetwork(it) } })
        due.zip(results).forEach { (instance, result) -> online[instance.id] = Online(now, result.get()) }
        return running.mapNotNull { instance ->
            online[instance.id]?.problem?.let { Finding(AlertKind.OFFLINE, instance.instanceName, it, instance.id.toString(), instance.id) }
        }
    }

    // ── 磁盘和 Redis ──

    private fun diskFindings(setting: AlertSetting, open: Set<String>): List<Finding> = disks.disks().mapNotNull { disk ->
        val alerting = Finding.keyOf(AlertKind.DISK, disk.id) in open
        val limit = (setting.minFreeGb.toLong() shl 30).let { if (alerting) it + it / 10 else it }
        if (disk.freeBytes >= limit) return@mapNotNull null
        Finding(AlertKind.DISK, disk.name, "只剩 %.1f GB，低于设定的 ${setting.minFreeGb} GB。空间用尽后桌面和后台都会出错，请清理旧备份或不用的镜像".format(disk.freeBytes / GB), disk.id)
    }

    private fun cacheFinding(): Finding? = try {
        redis.execute { it.ping() }
        null
    } catch (ex: DataAccessException) {
        log.debug("Redis 连不上", ex)
        Finding(AlertKind.CACHE, "Redis", "登录状态存在 Redis 里，恢复之前无法登录和使用管理后台，桌面不受影响")
    }

    override fun destroy() {
        checks.shutdownNow()
    }

    private companion object {
        val log = LoggerFactory.getLogger(AlertInspector::class.java)
        val ABOUT_DESKTOPS = setOf(AlertKind.DESKTOP, AlertKind.OFFLINE, AlertKind.ENTRY)
        val BUSY = setOf(DesktopStatus.STOPPING, DesktopStatus.REMOVING, DesktopStatus.BACKING_UP, DesktopStatus.RESTORING, DesktopStatus.UNKNOWN)
        val SLOW_START: Duration = Duration.ofMinutes(10)
        val NETWORK_INTERVAL: Duration = Duration.ofMinutes(5)
        const val GB = 1073741824.0

        fun names(items: List<DesktopInstance>): String =
            items.take(3).joinToString("、") { "「${it.instanceName}」" } + if (items.size > 3) "等 ${items.size} 台桌面" else ""
    }
}
