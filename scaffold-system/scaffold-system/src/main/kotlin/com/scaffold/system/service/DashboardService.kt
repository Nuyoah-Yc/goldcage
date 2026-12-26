package com.scaffold.system.service

import com.scaffold.framework.security.currentUsername
import com.scaffold.system.mapper.DashboardMapper
import org.springframework.stereotype.Service
import java.time.LocalDate
import kotlin.math.abs

@Service
class DashboardService(private val mapper: DashboardMapper, private val permissionResolver: SystemPermissionResolver) {

    fun summary(range: String): Map<String, Any?> {
        val hours = when (range) {
            "7d" -> 168
            "30d" -> 720
            else -> 24
        }
        val totalCalls = mapper.countApiCallsInHours(hours)
        val successCalls = mapper.countApiCallsSuccessInHours(hours)
        return linkedMapOf(
            "stats" to stats(),
            "trend" to trend(hours),
            "trendPrev" to if (hours <= 24) mapper.countLoginsPrev24h() else mapper.countLoginsPrevDays(hours / 24),
            "dailyOps" to dailyOps(),
            // 登录动态含账号和失败原因，与登录日志同一权限；没有权限时返回空列表
            "activities" to if (permissionResolver.hasPermission(currentUsername(), "monitor:loginlog:list")) mapper.selectActivities() else emptyList(),
            "roleDist" to mapper.selectRoleDistribution(),
            "trendTotal" to totalCalls,
            "successRate" to if (totalCalls > 0) Math.round(successCalls * 1000.0 / totalCalls) / 10.0 else 100.0,
        )
    }

    /** 近 7 天按日操作量，缺失的日期补 0；日期取数据库当天，避免与会话时区错位 */
    private fun dailyOps(): List<Map<String, Any?>> {
        val byDay = mapper.selectDailyOps()
            .mapNotNull { row -> (row["dayIndex"] as? Number)?.let { it.toInt() to row } }
            .toMap()
        val today = LocalDate.parse(mapper.selectToday())
        return (0 until 7).map { i ->
            val row = byDay[i]
            linkedMapOf(
                "date" to today.minusDays((6 - i).toLong()).toString(),
                "total" to (row?.let { (it["total"] as Number).toLong() } ?: 0L),
                "failed" to (row?.let { (it["failed"] as Number).toLong() } ?: 0L),
            )
        }
    }

    private fun stats(): List<Map<String, Any?>> {
        val users = mapper.countUsers()
        val online = mapper.countOnlineUsers(1)
        val roles = mapper.countRoles()
        val apiCalls = mapper.countApiCalls()

        val usersNew = mapper.countUsersCreatedSince1d()
        val online2h = mapper.countOnlineUsers(2)
        val rolesNew = mapper.countRolesCreatedSince1d()
        val apiPrev = mapper.countApiCallsPrev24h()

        return listOf(
            stat("users", "用户总数", users, "users", "ok", delta(users, usersNew)),
            stat("online", "在线用户", online, "monitor", "info", delta(online, online2h)),
            stat("roles", "角色数量", roles, "shield", "warn", delta(roles, rolesNew)),
            stat("api", "24h 接口调用", apiCalls, "command", "purple", deltaCompare(apiCalls, apiPrev)),
            stat("menus", "菜单项", mapper.countMenus(), "menu", "info", delta(1, 0)),
            stat("depts", "部门数", mapper.countDepts(), "dept", "ok", delta(1, 0)),
        )
    }

    private fun stat(key: String, label: String, value: Long, icon: String, tone: String, deltaInfo: DoubleArray): Map<String, Any?> =
        linkedMapOf(
            "key" to key,
            "label" to label,
            "value" to value,
            "icon" to icon,
            "tone" to tone,
            "delta" to deltaInfo[0],
            "up" to (deltaInfo[1] > 0),
            "fresh" to (deltaInfo.size > 2 && deltaInfo[2] > 0),
            "sub" to subText(key),
        )

    private fun delta(total: Long, recent: Long): DoubleArray {
        if (total == 0L) return doubleArrayOf(0.0, 0.0)
        val pct = Math.round(recent * 1000.0 / maxOf(total, 1L)) / 10.0
        return doubleArrayOf(pct, 1.0)
    }

    private fun deltaCompare(current: Long, previous: Long): DoubleArray {
        // 上一周期为 0 时无法计算环比，标记为「新增」（第三位），前端不再显示误导的 +100%
        if (previous == 0L) {
            val fresh = if (current > 0) 1.0 else 0.0
            return doubleArrayOf(0.0, fresh, fresh)
        }
        val pct = Math.round((current - previous) * 1000.0 / previous) / 10.0
        return doubleArrayOf(abs(pct), if (pct >= 0) 1.0 else -1.0)
    }

    private fun subText(key: String): String = when (key) {
        "users" -> "当前启用账号"
        "online" -> "最近 1 小时登录"
        "roles" -> "已启用角色"
        "api" -> "最近 24 小时操作"
        "menus" -> "目录 / 菜单 / 按钮"
        "depts" -> "未删除部门"
        else -> ""
    }

    private fun trend(hours: Int): List<Int> {
        if (hours <= 24) {
            val totalsByHoursAgo = bucketTotals(mapper.selectLoginTrend(), "hoursAgo")
            return (23 downTo 0).map { totalsByHoursAgo[it] ?: 0 }
        }
        val days = hours / 24
        val totalsByDay = bucketTotals(mapper.selectLoginTrendByDay(days), "dayIndex")
        return (0 until days).map { i -> totalsByDay[i] ?: 0 }
    }

    private fun bucketTotals(rows: List<Map<String, Any?>>, bucketKey: String): Map<Int, Int> =
        rows.mapNotNull { row ->
            val bucket = row[bucketKey] as Number?
            val total = row["total"] as Number?
            if (bucket != null && total != null) bucket.toInt() to total.toInt() else null
        }.toMap()
}
