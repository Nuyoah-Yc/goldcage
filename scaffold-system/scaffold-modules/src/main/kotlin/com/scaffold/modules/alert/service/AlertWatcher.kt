package com.scaffold.modules.alert.service

import com.scaffold.modules.alert.domain.AlertChannel
import com.scaffold.modules.alert.domain.AlertKind
import com.scaffold.modules.alert.domain.AlertRecord
import com.scaffold.modules.alert.domain.AlertSetting
import com.scaffold.modules.alert.domain.Finding
import com.scaffold.modules.alert.mapper.AlertMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 每隔一段时间巡检一次，把确认的问题记入 alert_record 并发出通知，不需要有人开着页面。
 * 后台自己停了或整台电脑关机时发不出通知，这种情况要靠外部监控访问 `/api/health`。
 */
@Component
class AlertWatcher(
    private val inspector: AlertInspector,
    private val mapper: AlertMapper,
    private val notifier: AlertNotifier,
    @Value("\${scaffold.alert.interval:30s}") private val interval: Duration,
    @Value("\${scaffold.alert.confirm:90s}") private val confirm: Duration,
    @Value("\${scaffold.alert.recover:60s}") recover: Duration,
    @Value("\${scaffold.db.timezone:Asia/Shanghai}") timeZone: String,
) : DisposableBean {

    private val tracker = AlertTracker(confirm, recover)
    private val zone: ZoneId = ZoneId.of(timeZone.trim())
    private val lock = ReentrantLock()

    @Volatile
    private var thread: Thread? = null

    /** 上一次读到的设置：数据库断开时仍能用它发出通知。 */
    private var setting = AlertSetting()
    private var databaseDownSince: Instant? = null
    private var databaseNotified = false
    private var cleanedAt: Instant = Instant.EPOCH

    @EventListener(ApplicationReadyEvent::class)
    fun keepWatching() {
        // 间隔为零表示不自动巡检，由测试逐次调用
        if (interval.isZero) return
        thread = Thread.ofVirtual().name("alert-watcher").start {
            try {
                while (true) {
                    Thread.sleep(interval)
                    check(Instant.now())
                }
            } catch (_: InterruptedException) {
                // 后端正在关闭
            }
        }
    }

    /** 巡检一次。出错只记日志，不能让巡检停下来。 */
    fun check(now: Instant) = lock.withLock {
        try {
            inspect(now)
            databaseRecovered(now)
        } catch (ex: DataAccessException) {
            databaseFailed(now, ex)
        } catch (ex: InterruptedException) {
            throw ex
        } catch (ex: Exception) {
            log.warn("故障巡检出错：{}", ex.message, ex)
        }
    }

    private fun inspect(now: Instant) {
        setting = mapper.selectSetting()
        val open = mapper.selectOpen().associateBy { it.alertKey }
        val inspection = inspector.inspect(now, setting, open.keys)
        val changes = tracker.update(now, inspection, open.keys)

        for (raised in changes.raised) {
            if (mapper.insert(recordOf(raised.finding, raised.since), local(now)) > 0) log.warn("故障告警：{}「{}」{}", raised.finding.kind.text, raised.finding.target, raised.finding.detail)
        }
        for (finding in inspection.findings) {
            val detail = finding.detail.take(MAX_DETAIL)
            if (open[finding.key]?.detail.let { it != null && it != detail }) mapper.updateDetail(finding.key, detail)
        }
        for (key in changes.resolved) {
            mapper.resolve(key, local(now))
            open[key]?.let { log.info("故障已恢复：{}「{}」", it.title, it.target) }
        }

        deliver(now)
        if (cleanedAt.plus(Duration.ofDays(1)).isBefore(now)) {
            mapper.deleteResolvedBefore(local(now).minusDays(KEEP_DAYS))
            cleanedAt = now
        }
    }

    // ── 通知 ──

    /** 同一次巡检的通知合成一条消息；没有送达的逐渐拉长间隔重试。 */
    private fun deliver(now: Instant) {
        val due = mapper.selectDueNotices(local(now))
        if (due.isEmpty()) return
        if (setting.target == AlertChannel.NONE) {
            due.forEach { mapper.updateNotice(it.id, "none", null, 0, null) }
            return
        }
        try {
            notifier.send(setting, AlertNotifier.textOf(due), due)
            due.forEach { mapper.updateNotice(it.id, "sent", null, 0, null) }
        } catch (ex: NoticeException) {
            log.warn("告警没有送达：{}", ex.message)
            for (row in due) {
                val retry = row.noticeAttempts + 1 < MAX_ATTEMPTS
                val retryAt = local(now).plus(RETRY_DELAY.multipliedBy(1L shl row.noticeAttempts))
                mapper.updateNotice(row.id, if (retry) "pending" else "failed", ex.message?.take(300), 1, retryAt.takeIf { retry })
            }
        }
    }

    // ── 数据库断开：记录写不进去，只能直接通知，恢复后补记 ──

    private fun databaseFailed(now: Instant, ex: DataAccessException) {
        val since = databaseDownSince ?: now.also { databaseDownSince = it }
        log.warn("巡检时数据库连不上：{}", ex.mostSpecificCause.message)
        if (databaseNotified || now.isBefore(since.plus(confirm))) return
        if (setting.target == AlertChannel.NONE) return
        try {
            notifier.send(setting, AlertNotifier.textOf(listOf(databaseRecord(since))), listOf(databaseRecord(since)))
            databaseNotified = true
        } catch (ex: NoticeException) {
            log.warn("告警没有送达：{}", ex.message)
        }
    }

    private fun databaseRecovered(now: Instant) {
        val since = databaseDownSince ?: return
        databaseDownSince = null
        databaseNotified = false
        // 与其他问题一样，很快恢复的不记
        if (!now.isBefore(since.plus(confirm))) mapper.insert(databaseRecord(since).apply { resolvedAt = local(now) }, local(now))
    }

    private fun databaseRecord(since: Instant) =
        recordOf(Finding(AlertKind.DATABASE, "PostgreSQL", "恢复之前无法使用管理后台，正在运行的桌面不受影响"), since)

    private fun recordOf(finding: Finding, since: Instant) = AlertRecord().apply {
        alertKey = finding.key
        kind = finding.kind.code
        desktopId = finding.desktopId
        target = finding.target.take(100)
        detail = finding.detail.take(MAX_DETAIL)
        startedAt = local(since)
    }

    /**
     * 按数据库会话的时区写入：持续时间由数据库用当前时间相减得出，用程序所在电脑的时区会差几个小时。
     * 时间列只到秒并且四舍五入，先截断，否则「现在就发」会变成下一秒，晚一轮才发出。
     */
    private fun local(time: Instant): LocalDateTime = LocalDateTime.ofInstant(time, zone).truncatedTo(ChronoUnit.SECONDS)

    override fun destroy() {
        thread?.interrupt()
    }

    private companion object {
        val log = LoggerFactory.getLogger(AlertWatcher::class.java)
        const val MAX_DETAIL = 1000
        const val KEEP_DAYS = 180L

        /** 30 秒起每次加倍，第 10 次大约在 4 小时后。 */
        const val MAX_ATTEMPTS = 10
        val RETRY_DELAY: Duration = Duration.ofSeconds(30)
    }
}
