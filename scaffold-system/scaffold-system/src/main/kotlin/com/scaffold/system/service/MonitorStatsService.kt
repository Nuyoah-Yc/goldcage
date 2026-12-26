package com.scaffold.system.service

import com.scaffold.framework.param.ParamReader
import com.scaffold.system.mapper.MonitorStatsMapper
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/**
 * 监控日志只读统计：操作 / 登录日志概览与趋势，以及当日按模块聚合的时间轴泳道。
 */
@Service
class MonitorStatsService(
    private val mapper: MonitorStatsMapper,
    private val params: ParamReader,
) {

    fun operStats(range: String?): Map<String, Any?> {
        val window = window(range)
        val overview = mapper.selectOperOverview(window.since)
        val total = number(overview["total"])
        val failed = number(overview["failed"])
        val costCount = number(overview["costCount"])
        val p95Offset = ceil(costCount * 0.95).toLong() - 1
        return linkedMapOf(
            "range" to window.range,
            "total" to total,
            "failed" to failed,
            "successRate" to successRate(total, failed),
            "avgCost" to number(overview["avgCost"]),
            "p95Cost" to if (costCount == 0L) 0L else (mapper.selectOperCostAt(window.since, p95Offset) ?: 0L),
            "activeUsers" to number(overview["activeUsers"]),
            "series" to series(
                window,
                if (window.hourly) mapper.selectOperHourly(window.since, window.now) else mapper.selectOperDaily(window.since, window.now),
            ),
        )
    }

    fun loginStats(range: String?): Map<String, Any?> {
        val window = window(range)
        val overview = mapper.selectLoginOverview(window.since)
        val total = number(overview["total"])
        val failed = number(overview["failed"])
        return linkedMapOf(
            "range" to window.range,
            "total" to total,
            "failed" to failed,
            "successRate" to successRate(total, failed),
            "users" to number(overview["users"]),
            "ips" to number(overview["ips"]),
            "series" to series(
                window,
                if (window.hourly) mapper.selectLoginHourly(window.since, window.now) else mapper.selectLoginDaily(window.since, window.now),
            ),
        )
    }

    /**
     * 登录热力：最近 days 天按「星期 × 小时」聚合，cells 只回传有数据的格子；
     * anomalies 为同一 IP / 同一账号失败次数达到阈值的聚合告警。
     */
    fun loginHeatmap(days: Int): Map<String, Any?> {
        val span = if (days >= 30) 30 else 7
        val now = LocalDateTime.parse(mapper.selectDbNow(), DB_TIME)
        val since = now.toLocalDate().minusDays(span - 1L).atStartOfDay().format(DB_TIME)
        val threshold = params.int(ALERT_THRESHOLD_KEY, DEFAULT_ALERT_THRESHOLD).coerceAtLeast(1)
        val cells = mapper.selectLoginHeatmap(since).map { row ->
            linkedMapOf(
                "dow" to number(row["dow"]),
                "hour" to number(row["hour"]),
                "total" to number(row["total"]),
                "failed" to number(row["failed"]),
            )
        }
        val anomalies = (mapper.selectLoginIpAnomalies(since, threshold).map { anomaly("ip", it) } +
            mapper.selectLoginUserAnomalies(since, threshold).map { anomaly("user", it) })
            .sortedByDescending { it["failed"] as Long }

        return linkedMapOf(
            "days" to span,
            "since" to since,
            "threshold" to threshold,
            "cells" to cells,
            "anomalies" to anomalies,
        )
    }

    private fun anomaly(kind: String, row: Map<String, Any?>): Map<String, Any?> = linkedMapOf(
        "kind" to kind,
        "key" to row["key"].toString(),
        "failed" to number(row["failed"]),
        "total" to number(row["total"]),
        "spread" to number(row["users"]),
        "firstTime" to row["firstTime"],
        "lastTime" to row["lastTime"],
    )

    /**
     * 当日泳道：按模块分道，同模块相邻操作间隔不超过 15 分钟合为一块。
     * 时间以当日秒数表示（0–86400），前端按比例落在 00:00–24:00 横轴上。
     */
    fun operTimeline(date: LocalDate?): Map<String, Any?> {
        val dbNow = LocalDateTime.parse(mapper.selectDbNow(), DB_TIME)
        val day = date ?: dbNow.toLocalDate()

        val lanes = LinkedHashMap<String, MutableList<TimelineBlock>>()
        val open = HashMap<String, TimelineBlock>()
        for (point in mapper.selectOperPointsOfDay(day.atStartOfDay().format(DB_TIME))) {
            val module = point["module"].toString()
            val sec = number(point["sec"]).toInt()
            var block = open[module]
            if (block == null || sec - block.endSec > MERGE_GAP_SECONDS) {
                block = TimelineBlock(startSec = sec, endSec = sec)
                lanes.getOrPut(module) { mutableListOf() } += block
                open[module] = block
            }
            block.absorb(point, sec)
        }

        val laneRows = lanes.map { (module, blocks) ->
            linkedMapOf(
                "module" to module,
                "count" to blocks.sumOf { it.count },
                "blocks" to blocks.map(TimelineBlock::toMap),
            )
        }.sortedByDescending { it["count"] as Long }

        return linkedMapOf(
            "date" to day.toString(),
            "nowSec" to if (day == dbNow.toLocalDate()) dbNow.toLocalTime().toSecondOfDay() else null,
            "lanes" to laneRows,
        )
    }

    private fun series(window: Window, rows: List<Map<String, Any?>>): List<Map<String, Any?>> {
        val byAgo = rows.associateBy { number(it["ago"]).toInt() }
        return (0 until window.buckets).map { i ->
            val ago = window.buckets - 1 - i
            val row = byAgo[ago]
            linkedMapOf(
                "bucket" to if (window.hourly) {
                    window.nowTime.minusHours(ago.toLong()).format(HOUR_LABEL)
                } else {
                    window.nowTime.toLocalDate().minusDays(ago.toLong()).format(DAY_LABEL)
                },
                "total" to (row?.let { number(it["total"]) } ?: 0L),
                "failed" to (row?.let { number(it["failed"]) } ?: 0L),
            )
        }
    }

    private fun window(range: String?): Window {
        val now = LocalDateTime.parse(mapper.selectDbNow(), DB_TIME)
        return when (range) {
            "7d" -> Window("7d", false, 7, now, now.toLocalDate().minusDays(6).atStartOfDay())
            "30d" -> Window("30d", false, 30, now, now.toLocalDate().minusDays(29).atStartOfDay())
            else -> Window("24h", true, 24, now, now.minusHours(24))
        }
    }

    /** 统计窗口：时间边界以数据库时钟格式化为字符串传入 SQL。 */
    private class Window(
        val range: String,
        val hourly: Boolean,
        val buckets: Int,
        val nowTime: LocalDateTime,
        sinceTime: LocalDateTime,
    ) {
        val now: String = nowTime.format(DB_TIME)
        val since: String = sinceTime.format(DB_TIME)
    }

    /** 泳道中的一个时间块：同模块相邻操作合并，最多保留 [BLOCK_ID_LIMIT] 个日志 ID。 */
    private class TimelineBlock(val startSec: Int, var endSec: Int) {
        var count = 0L
        var failed = 0L
        var maxCost = 0L
        val ids = mutableListOf<Long>()

        fun absorb(point: Map<String, Any?>, sec: Int) {
            endSec = sec
            count++
            if (number(point["result"]) == 0L) {
                failed++
            }
            maxCost = maxOf(maxCost, number(point["cost"]))
            if (ids.size < BLOCK_ID_LIMIT) {
                ids += number(point["id"])
            }
        }

        fun toMap(): Map<String, Any?> = linkedMapOf(
            "startSec" to startSec,
            "endSec" to endSec,
            "count" to count,
            "failed" to failed,
            "maxCost" to maxCost,
            "ids" to ids,
        )
    }

    companion object {
        /** 同一模块两次操作间隔不超过 15 分钟时合并为一个时间块 */
        const val MERGE_GAP_SECONDS = 15 * 60

        /** 每个时间块最多回传的日志 ID 数，供前端定位明细 */
        const val BLOCK_ID_LIMIT = 50

        private const val ALERT_THRESHOLD_KEY = "sys.login.alertThreshold"

        /** 登录失败达到该次数即列为异常，可由参数 sys.login.alertThreshold 覆盖 */
        const val DEFAULT_ALERT_THRESHOLD = 5

        private val DB_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val HOUR_LABEL = DateTimeFormatter.ofPattern("HH:00")
        private val DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd")

        private fun successRate(total: Long, failed: Long): Double =
            if (total > 0) Math.round((total - failed) * 1000.0 / total) / 10.0 else 100.0

        private fun number(value: Any?): Long = (value as? Number)?.toLong() ?: 0L
    }
}
