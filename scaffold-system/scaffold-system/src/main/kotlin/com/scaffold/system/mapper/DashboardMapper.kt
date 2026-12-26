package com.scaffold.system.mapper

import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

/**
 * 工作台统计（PostgreSQL）。时间以会话时区的 LOCALTIMESTAMP / CURRENT_DATE 为准；
 * 驼峰别名必须加双引号，否则 PostgreSQL 会转成小写。登录统计只计 event_type = 'LOGIN'，不含退出。
 */
@Mapper
interface DashboardMapper {

    @Select("SELECT COUNT(*) FROM sys_user WHERE deleted = 0")
    fun countUsers(): Long

    /** 近 hours 小时内登录过且最近一次记录不是退出的账号数，同一账号只计一次。 */
    @Select(
        """
        SELECT COUNT(*)
        FROM (
            SELECT DISTINCT ON (lower(username)) event_type
            FROM sys_login_log
            WHERE status = 1 AND login_time >= LOCALTIMESTAMP - #{hours} * INTERVAL '1 hour'
            ORDER BY lower(username), login_time DESC, id DESC
        ) latest
        WHERE event_type = 'LOGIN'
        """
    )
    fun countOnlineUsers(@Param("hours") hours: Int): Long

    @Select("SELECT COUNT(*) FROM sys_role WHERE deleted = 0")
    fun countRoles(): Long

    @Select("SELECT COUNT(*) FROM sys_menu")
    fun countMenus(): Long

    @Select("SELECT COUNT(*) FROM sys_dept WHERE deleted = 0")
    fun countDepts(): Long

    @Select("SELECT COUNT(*) FROM sys_oper_log WHERE oper_time >= LOCALTIMESTAMP - INTERVAL '24 hours'")
    fun countApiCalls(): Long

    /** 近 24 个整点小时的登录量：hoursAgo 0 为当前小时，23 为最早一小时 */
    @Select(
        """
        SELECT CAST(EXTRACT(EPOCH FROM (date_trunc('hour', LOCALTIMESTAMP) - date_trunc('hour', login_time))) / 3600 AS INTEGER) AS "hoursAgo",
               COUNT(*) AS total
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= date_trunc('hour', LOCALTIMESTAMP) - INTERVAL '23 hours'
        GROUP BY 1
        """
    )
    fun selectLoginTrend(): List<Map<String, Any?>>

    @Select("SELECT COUNT(*) FROM sys_user WHERE deleted = 0 AND create_time >= LOCALTIMESTAMP - INTERVAL '1 day'")
    fun countUsersCreatedSince1d(): Long

    @Select("SELECT COUNT(*) FROM sys_role WHERE deleted = 0 AND create_time >= LOCALTIMESTAMP - INTERVAL '1 day'")
    fun countRolesCreatedSince1d(): Long

    @Select(
        """
        SELECT COUNT(*)
        FROM sys_oper_log
        WHERE oper_time >= LOCALTIMESTAMP - INTERVAL '48 hours'
          AND oper_time < LOCALTIMESTAMP - INTERVAL '24 hours'
        """
    )
    fun countApiCallsPrev24h(): Long

    @Select(
        """
        SELECT r.data_scope AS label, COUNT(u.id) AS value
        FROM sys_role r
        LEFT JOIN sys_user_role ur ON r.id = ur.role_id
        LEFT JOIN sys_user u ON u.id = ur.user_id AND u.deleted = 0
        WHERE r.deleted = 0
        GROUP BY r.data_scope
        ORDER BY value DESC, label
        """
    )
    fun selectRoleDistribution(): List<Map<String, Any?>>

    @Select("SELECT COUNT(*) FROM sys_oper_log WHERE oper_time >= LOCALTIMESTAMP - #{hours} * INTERVAL '1 hour'")
    fun countApiCallsInHours(@Param("hours") hours: Int): Long

    @Select("SELECT COUNT(*) FROM sys_oper_log WHERE oper_time >= LOCALTIMESTAMP - #{hours} * INTERVAL '1 hour' AND result = 1")
    fun countApiCallsSuccessInHours(@Param("hours") hours: Int): Long

    /** 近 days 天按日登录量：dayIndex 0 为 days-1 天前，days-1 为今天 */
    @Select(
        """
        SELECT CAST(login_time AS DATE) - (CURRENT_DATE - (#{days} - 1)) AS "dayIndex", COUNT(*) AS total
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CURRENT_DATE - (#{days} - 1)
        GROUP BY 1
        ORDER BY 1
        """
    )
    fun selectLoginTrendByDay(@Param("days") days: Int): List<Map<String, Any?>>

    @Select(
        """
        SELECT username AS who,
               CASE status WHEN 1 THEN '登录系统' ELSE '登录失败' END AS action,
               COALESCE(msg, '登录') AS target,
               to_char(login_time, 'YYYY-MM-DD HH24:MI') AS "time",
               CASE status WHEN 1 THEN 'ok' ELSE 'danger' END AS tint
        FROM sys_login_log
        ORDER BY login_time DESC, id DESC
        LIMIT 8
        """
    )
    fun selectActivities(): List<Map<String, Any?>>

    /** 上一周期登录数（24 小时档）：与 [selectLoginTrend] 的窗口首尾相接的前 24 个整点小时 */
    @Select(
        """
        SELECT COUNT(*)
        FROM sys_login_log
        WHERE event_type = 'LOGIN'
          AND login_time >= date_trunc('hour', LOCALTIMESTAMP) - INTERVAL '47 hours'
          AND login_time < date_trunc('hour', LOCALTIMESTAMP) - INTERVAL '23 hours'
        """
    )
    fun countLoginsPrev24h(): Long

    /** 上一周期登录数（按天档）：与当前 days 天窗口等长的前一段 */
    @Select(
        """
        SELECT COUNT(*)
        FROM sys_login_log
        WHERE event_type = 'LOGIN'
          AND login_time >= CURRENT_DATE - (#{days} * 2 - 1)
          AND login_time < CURRENT_DATE - (#{days} - 1)
        """
    )
    fun countLoginsPrevDays(@Param("days") days: Int): Long

    @Select("SELECT to_char(CURRENT_DATE, 'YYYY-MM-DD')")
    fun selectToday(): String

    /** 近 7 天按日操作量：dayIndex 0 为 6 天前，6 为今天 */
    @Select(
        """
        SELECT CAST(oper_time AS DATE) - (CURRENT_DATE - 6) AS "dayIndex",
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE result = 0) AS failed
        FROM sys_oper_log
        WHERE oper_time >= CURRENT_DATE - 6
        GROUP BY 1
        """
    )
    fun selectDailyOps(): List<Map<String, Any?>>
}
